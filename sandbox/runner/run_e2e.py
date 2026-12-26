#!/usr/bin/env python3
"""Self-contained live SIP E2E suite for SimplePBX."""

from __future__ import annotations

import asyncio
import hashlib
import os
import re
import secrets
import socket
import subprocess
import sys
import threading
import time
from dataclasses import dataclass
from typing import Any, Callable

import httpx
import websockets


SCENARIOS_DIR = "/app/scenarios"
MEDIA_DIR = "/app/media"
CSRF_HEADERS = {"X-SimplePBX-CSRF": "1"}


def env_required(name: str) -> str:
    val = os.environ.get(name, "").strip()
    if not val:
        raise RuntimeError(f"Required env var {name} is missing or empty")
    return val


def local_ip_for(remote_host: str, remote_port: int = 5060) -> str:
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        s.connect((remote_host, remote_port))
        return s.getsockname()[0]


def resolve_ip(host: str) -> str:
    return socket.gethostbyname(host)


def run_cmd(cmd: list[str], timeout: float = 30.0) -> subprocess.CompletedProcess[str]:
    return subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)


def wait_until(desc: str, fn: Callable[[], Any], timeout: float = 20.0, interval: float = 0.4) -> Any:
    deadline = time.monotonic() + timeout
    last_err: Exception | None = None
    last_val: Any = None
    while time.monotonic() < deadline:
        try:
            val = fn()
            if val:
                return val
            last_val = val
        except Exception as exc:  # noqa: BLE001
            last_err = exc
        time.sleep(interval)
    detail = f"last_err={last_err}" if last_err else f"last_val={last_val!r}"
    raise AssertionError(f"Timed out waiting for {desc} ({detail})")


@dataclass
class ScenarioResult:
    name: str
    passed: bool
    detail: str
    duration: float


class SipUasServer:
    """Lightweight UDP SIP UAS that answers OPTIONS keepalives and INVITE calls reliably."""

    def __init__(self, bind_ip: str, bind_port: int, media_port: int = 16000) -> None:
        self.bind_ip = bind_ip
        self.bind_port = bind_port
        self.media_port = media_port
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.sock.bind((bind_ip, bind_port))
        self.sock.settimeout(0.2)
        self._stop = threading.Event()
        self._lock = threading.Lock()
        self.accept_calls = True
        self.invite_count = 0
        self.answered_count = 0
        self._thread = threading.Thread(target=self._serve, daemon=True)
        self._thread.start()

    def reset_counters(self, accept_calls: bool = True) -> None:
        with self._lock:
            self.accept_calls = accept_calls
            self.invite_count = 0
            self.answered_count = 0

    def counts(self) -> tuple[int, int]:
        with self._lock:
            return self.invite_count, self.answered_count

    def close(self) -> None:
        self._stop.set()
        self._thread.join(timeout=2)
        self.sock.close()

    @staticmethod
    def _headers(text: str) -> dict[str, list[str]]:
        hdrs: dict[str, list[str]] = {}
        head = text.split("\r\n\r\n", 1)[0]
        for line in head.split("\r\n")[1:]:
            if ":" in line:
                k, v = line.split(":", 1)
                hdrs.setdefault(k.strip().lower(), []).append(v.strip())
        return hdrs

    def _reply(self, addr: tuple[str, int], start_line: str, hdrs: dict[str, list[str]], to_tag: str | None = None, body: str = "", content_type: str | None = None, add_contact: bool = False) -> None:
        lines = [start_line]
        for via in hdrs.get("via", []):
            lines.append(f"Via: {via}")
        if "from" in hdrs:
            lines.append(f"From: {hdrs['from'][0]}")
        if "to" in hdrs:
            to_val = hdrs["to"][0]
            if to_tag and ";tag=" not in to_val.lower():
                to_val = f"{to_val};tag={to_tag}"
            lines.append(f"To: {to_val}")
        if "call-id" in hdrs:
            lines.append(f"Call-ID: {hdrs['call-id'][0]}")
        if "cseq" in hdrs:
            lines.append(f"CSeq: {hdrs['cseq'][0]}")
        if add_contact:
            lines.append(f"Contact: <sip:uas@{self.bind_ip}:{self.bind_port};transport=UDP>")
        if content_type:
            lines.append(f"Content-Type: {content_type}")
        body_bytes = body.encode("utf-8")
        lines.append(f"Content-Length: {len(body_bytes)}")
        msg = ("\r\n".join(lines) + "\r\n\r\n").encode("utf-8") + body_bytes
        self.sock.sendto(msg, addr)

    def _serve(self) -> None:
        while not self._stop.is_set():
            try:
                data, addr = self.sock.recvfrom(65535)
            except socket.timeout:
                continue
            except OSError:
                break
            text = data.decode("utf-8", errors="replace")
            first = text.split("\r\n", 1)[0]
            hdrs = self._headers(text)
            if first.startswith("OPTIONS "):
                self._reply(addr, "SIP/2.0 200 OK", hdrs, to_tag=secrets.token_hex(4), add_contact=True)
            elif first.startswith("INVITE "):
                tag = secrets.token_hex(6)
                with self._lock:
                    self.invite_count += 1
                    accept = self.accept_calls
                if not accept:
                    self._reply(addr, "SIP/2.0 486 Busy Here", hdrs, to_tag=tag)
                    continue
                self._reply(addr, "SIP/2.0 100 Trying", hdrs)
                self._reply(addr, "SIP/2.0 180 Ringing", hdrs, to_tag=tag, add_contact=True)
                time.sleep(0.15)
                sdp = (
                    "v=0\r\n"
                    f"o=uas 1 1 IN IP4 {self.bind_ip}\r\n"
                    "s=SimplePBX Sandbox UAS\r\n"
                    f"c=IN IP4 {self.bind_ip}\r\n"
                    "t=0 0\r\n"
                    f"m=audio {self.media_port} RTP/AVP 0 8 101\r\n"
                    "a=rtpmap:0 PCMU/8000\r\n"
                    "a=rtpmap:8 PCMA/8000\r\n"
                    "a=rtpmap:101 telephone-event/8000\r\n"
                    "a=fmtp:101 0-16\r\n"
                    "a=sendrecv\r\n"
                )
                self._reply(addr, "SIP/2.0 200 OK", hdrs, to_tag=tag, body=sdp, content_type="application/sdp", add_contact=True)
                with self._lock:
                    self.answered_count += 1
            elif first.startswith("BYE ") or first.startswith("CANCEL "):
                self._reply(addr, "SIP/2.0 200 OK", hdrs, to_tag=secrets.token_hex(4))
            elif first.startswith("SIP/2.0 "):
                with self._lock:
                    self._last_response = text

    def register(self, remote_ip: str, remote_port: int, username: str, password: str, expires: int = 600) -> None:
        """Send authenticated REGISTER from this already-bound UAS socket so OPTIONS never hit a closed port."""
        uri = f"sip:{remote_ip}:{remote_port}"
        call_id = f"{secrets.token_hex(12)}@{self.bind_ip}"
        tag = secrets.token_hex(6)

        def send_and_wait(cseq: int, auth_header: str | None = None) -> str:
            with self._lock:
                self._last_response = ""
            branch = f"z9hG4bK{secrets.token_hex(8)}"
            lines = [
                f"REGISTER {uri} SIP/2.0",
                f"Via: SIP/2.0/UDP {self.bind_ip}:{self.bind_port};branch={branch}",
                "Max-Forwards: 70",
                f"From: <sip:{username}@{remote_ip}>;tag={tag}",
                f"To: <sip:{username}@{remote_ip}>",
                f"Call-ID: {call_id}",
                f"CSeq: {cseq} REGISTER",
                f"Contact: <sip:{username}@{self.bind_ip}:{self.bind_port};transport=UDP>",
            ]
            if auth_header:
                lines.append(f"Authorization: {auth_header}")
            lines.append(f"Expires: {expires}")
            lines.append("Content-Length: 0")
            self.sock.sendto(("\r\n".join(lines) + "\r\n\r\n").encode("utf-8"), (remote_ip, remote_port))
            deadline = time.monotonic() + 5.0
            while time.monotonic() < deadline:
                with self._lock:
                    if self._last_response:
                        return self._last_response
                time.sleep(0.05)
            raise AssertionError(f"Timed out waiting for REGISTER response for {username}")

        resp1 = send_and_wait(1)
        if not resp1.startswith("SIP/2.0 401 "):
            raise AssertionError(f"Expected 401 on REGISTER {username}, got {resp1[:200]!r}")
        match = re.search(r"^WWW-Authenticate:\s*(.+)$", resp1, re.IGNORECASE | re.MULTILINE)
        if not match:
            raise AssertionError(f"Missing WWW-Authenticate on REGISTER {username}")
        auth = compute_digest_auth("REGISTER", uri, username, password, match.group(1).strip())
        resp2 = send_and_wait(2, auth)
        if not resp2.startswith("SIP/2.0 200 "):
            raise AssertionError(f"Expected 200 OK on REGISTER {username}, got {resp2[:200]!r}")


class SippRunner:
    def __init__(self, asterisk_host: str, asterisk_port: int) -> None:
        self.asterisk_host = asterisk_host
        self.asterisk_ip = resolve_ip(asterisk_host)
        self.asterisk_port = asterisk_port
        self.local_ip = local_ip_for(self.asterisk_ip, asterisk_port)

    def _base_cmd(self, scenario_file: str, local_port: int, extra: list[str]) -> list[str]:
        return [
            "sipp",
            f"{self.asterisk_ip}:{self.asterisk_port}",
            "-sf",
            f"{SCENARIOS_DIR}/{scenario_file}",
            "-i",
            self.local_ip,
            "-p",
            str(local_port),
            "-m",
            "1",
            "-nostdin",
            "-nd",
            "-trace_err",
            "-error_file",
            f"/tmp/sipp_{scenario_file}_{local_port}.err",
            *extra,
        ]

    def _read_err(self, scenario_file: str, local_port: int) -> str:
        path = f"/tmp/sipp_{scenario_file}_{local_port}.err"
        if os.path.exists(path):
            try:
                with open(path, "r", encoding="utf-8", errors="replace") as f:
                    return f.read()[-1200:]
            except OSError:
                return ""
        return ""

    def register(self, ext: str, password: str, local_port: int, expires: int = 300) -> None:
        cmd = self._base_cmd(
            "register.xml",
            local_port,
            [
                "-s", ext,
                "-au", ext,
                "-ap", password,
                "-key", "expires", str(expires),
            ],
        )
        proc = run_cmd(cmd, timeout=15)
        if proc.returncode != 0:
            err = self._read_err("register.xml", local_port)
            raise AssertionError(
                f"SIPp REGISTER {ext} failed (rc={proc.returncode}): {proc.stderr[-500:]} {err}"
            )

    def start_uas(self, local_port: int, media_port: int = 16000) -> subprocess.Popen[str]:
        cmd = self._base_cmd(
            "uas_answer.xml",
            local_port,
            [
                "-mp", str(media_port),
                "-recv_timeout", "30000",
            ],
        )
        return subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)

    def start_uac(
        self,
        scenario: str,
        ext: str,
        password: str,
        target: str,
        local_port: int,
        media_port: int = 17000,
        extra_keys: dict[str, str] | None = None,
        recv_timeout_ms: int = 25000,
    ) -> subprocess.Popen[str]:
        extra = [
            "-s", ext,
            "-au", ext,
            "-ap", password,
            "-mp", str(media_port),
            "-key", "target", target,
            "-recv_timeout", str(recv_timeout_ms),
        ]
        for k, v in (extra_keys or {}).items():
            if k == "hold_ms":
                extra.extend(["-d", v])
            else:
                extra.extend(["-key", k, v])
        cmd = self._base_cmd(scenario, local_port, extra)
        return subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)

    def wait_proc(self, proc: subprocess.Popen[str], label: str, scenario: str, local_port: int, timeout: float = 35.0) -> None:
        try:
            _, stderr = proc.communicate(timeout=timeout)
        except subprocess.TimeoutExpired as exc:
            proc.kill()
            proc.communicate()
            err = self._read_err(scenario, local_port)
            raise AssertionError(f"SIPp {label} timed out after {timeout}s: {err}") from exc
        if proc.returncode != 0:
            err = self._read_err(scenario, local_port)
            raise AssertionError(f"SIPp {label} failed (rc={proc.returncode}): {stderr[-500:]} {err}")


def ami_originate(host: str, port: int, user: str, secret: str, did: str) -> str:
    """Send AMI Login + Originate to mock-sip-provider."""
    with socket.create_connection((host, port), timeout=10) as sock:
        sock.settimeout(5)
        banner = sock.recv(1024).decode("utf-8", errors="replace")
        if "Asterisk Call Manager" not in banner:
            raise AssertionError(f"Unexpected AMI banner: {banner!r}")

        def send_block(lines: list[str], action_id: str | None = None) -> str:
            if action_id:
                lines = [*lines, f"ActionID: {action_id}"]
            payload = ("\r\n".join(lines) + "\r\n\r\n").encode("utf-8")
            sock.sendall(payload)
            buf = ""
            deadline = time.monotonic() + 10.0
            while time.monotonic() < deadline:
                while "\r\n\r\n" not in buf:
                    data = sock.recv(4096)
                    if not data:
                        return buf
                    buf += data.decode("utf-8", errors="replace")
                block, buf = buf.split("\r\n\r\n", 1)
                if block.startswith("Response:"):
                    if action_id is None or f"ActionID: {action_id}" in block:
                        return block
            return buf

        login_resp = send_block([
            "Action: Login",
            f"Username: {user}",
            f"Secret: {secret}",
        ], action_id="login-1")
        if "Response: Success" not in login_resp:
            raise AssertionError(f"Mock provider AMI login failed: {login_resp!r}")

        orig_resp = send_block([
            "Action: Originate",
            f"Channel: PJSIP/{did}@simplepbx-peer",
            "Context: mock-hold",
            "Exten: s",
            "Priority: 1",
            "CallerID: Mock Caller <0305551234>",
            "Timeout: 15000",
            "Async: true",
        ], action_id="orig-1")
        send_block(["Action: Logoff"], action_id="logoff-1")
        if "Response: Success" not in orig_resp:
            raise AssertionError(f"Mock provider AMI Originate failed: {orig_resp!r}")
        return orig_resp


def compute_digest_auth(method: str, uri: str, username: str, password: str, challenge_header: str) -> str:
    params: dict[str, str] = {}
    raw = challenge_header.strip()
    if raw.lower().startswith("digest "):
        raw = raw[7:]
    for match in re.finditer(r'([A-Za-z0-9_-]+)=(?:"([^"]*)"|([^,\s]*))', raw):
        params[match.group(1).lower()] = match.group(2) if match.group(2) is not None else match.group(3)

    realm = params["realm"]
    nonce = params["nonce"]
    algorithm = params.get("algorithm", "MD5").upper()
    qop_raw = params.get("qop", "")
    opaque = params.get("opaque")

    def h(data: str) -> str:
        if algorithm == "SHA-256":
            return hashlib.sha256(data.encode("utf-8")).hexdigest()
        return hashlib.md5(data.encode("utf-8")).hexdigest()

    ha1 = h(f"{username}:{realm}:{password}")
    ha2 = h(f"{method}:{uri}")
    parts = [
        f'username="{username}"',
        f'realm="{realm}"',
        f'nonce="{nonce}"',
        f'uri="{uri}"',
        f"algorithm={algorithm}",
    ]
    if "auth" in [q.strip().lower() for q in qop_raw.split(",") if q.strip()]:
        nc = "00000001"
        cnonce = secrets.token_hex(8)
        response = h(f"{ha1}:{nonce}:{nc}:{cnonce}:auth:{ha2}")
        parts.extend([f'qop=auth', f'nc={nc}', f'cnonce="{cnonce}"', f'response="{response}"'])
    else:
        response = h(f"{ha1}:{nonce}:{ha2}")
        parts.append(f'response="{response}"')
    if opaque is not None:
        parts.append(f'opaque="{opaque}"')
    return "Digest " + ", ".join(parts)


async def test_ws_events_collect(ws_url: str, cookie_header: str, received: list[str], stop_event: asyncio.Event) -> None:
    async with websockets.connect(ws_url, additional_headers={"Cookie": cookie_header}) as ws:
        while not stop_event.is_set():
            try:
                msg = await asyncio.wait_for(ws.recv(), timeout=0.5)
                received.append(str(msg))
            except asyncio.TimeoutError:
                continue


async def test_webrtc_ws_register(ws_url: str, cookie_header: str, auth_user: str, password: str, domain: str) -> str:
    uri = f"sip:{domain}"
    call_id = f"{secrets.token_hex(12)}@sandbox"
    branch1 = f"z9hG4bK{secrets.token_hex(8)}"
    branch2 = f"z9hG4bK{secrets.token_hex(8)}"
    tag = secrets.token_hex(6)
    contact = f"<sip:{auth_user}@sandbox.invalid;transport=ws>"

    reg1 = (
        f"REGISTER {uri} SIP/2.0\r\n"
        f"Via: SIP/2.0/WSS sandbox.invalid;branch={branch1}\r\n"
        f"Max-Forwards: 70\r\n"
        f"From: <sip:{auth_user}@{domain}>;tag={tag}\r\n"
        f"To: <sip:{auth_user}@{domain}>\r\n"
        f"Call-ID: {call_id}\r\n"
        f"CSeq: 1 REGISTER\r\n"
        f"Contact: {contact}\r\n"
        f"Expires: 120\r\n"
        f"Content-Length: 0\r\n\r\n"
    )

    async with websockets.connect(
        ws_url,
        additional_headers={"Cookie": cookie_header},
        subprotocols=["sip"],
    ) as ws:
        if ws.subprotocol != "sip":
            raise AssertionError(f"Expected negotiated subprotocol 'sip', got {ws.subprotocol!r}")
        await ws.send(reg1)
        resp1 = str(await asyncio.wait_for(ws.recv(), timeout=10))
        if not resp1.startswith("SIP/2.0 401 "):
            raise AssertionError(f"Expected 401 challenge on /ws/sip REGISTER, got: {resp1[:300]!r}")

        match = re.search(r"^WWW-Authenticate:\s*(.+)$", resp1, re.IGNORECASE | re.MULTILINE)
        if not match:
            raise AssertionError(f"Missing WWW-Authenticate header: {resp1!r}")
        auth_header = compute_digest_auth("REGISTER", uri, auth_user, password, match.group(1).strip())

        reg2 = (
            f"REGISTER {uri} SIP/2.0\r\n"
            f"Via: SIP/2.0/WSS sandbox.invalid;branch={branch2}\r\n"
            f"Max-Forwards: 70\r\n"
            f"From: <sip:{auth_user}@{domain}>;tag={tag}\r\n"
            f"To: <sip:{auth_user}@{domain}>\r\n"
            f"Call-ID: {call_id}\r\n"
            f"CSeq: 2 REGISTER\r\n"
            f"Contact: {contact}\r\n"
            f"Authorization: {auth_header}\r\n"
            f"Expires: 120\r\n"
            f"Content-Length: 0\r\n\r\n"
        )
        await ws.send(reg2)
        resp2 = str(await asyncio.wait_for(ws.recv(), timeout=10))
        if not resp2.startswith("SIP/2.0 200 "):
            raise AssertionError(f"Expected 200 OK on authenticated /ws/sip REGISTER, got: {resp2[:300]!r}")
        return resp2.splitlines()[0]


def main() -> int:
    base_url = env_required("SIMPLEPBX_URL").rstrip("/")
    ws_base = base_url.replace("http://", "ws://").replace("https://", "wss://")
    admin_user = os.environ.get("SIMPLEPBX_ADMIN_USER", "admin").strip() or "admin"
    admin_password = os.environ.get("SIMPLEPBX_ADMIN_PASSWORD", "").strip() or secrets.token_urlsafe(20)
    asterisk_host = env_required("ASTERISK_HOST")
    asterisk_sip_port = int(os.environ.get("ASTERISK_SIP_PORT", "5060"))
    mock_host = env_required("MOCK_PROVIDER_HOST")
    mock_trunk_user = env_required("MOCK_TRUNK_USER")
    mock_trunk_secret = env_required("MOCK_TRUNK_SECRET")
    mock_ami_user = env_required("MOCK_AMI_USER")
    mock_ami_secret = env_required("MOCK_AMI_SECRET")

    sipp = SippRunner(asterisk_host, asterisk_sip_port)
    client = httpx.Client(base_url=base_url, timeout=20.0)
    results: list[ScenarioResult] = []
    ctx: dict[str, Any] = {}

    def run_scenario(name: str, fn: Callable[[], str]) -> bool:
        t0 = time.monotonic()
        try:
            detail = fn()
            results.append(ScenarioResult(name, True, detail, time.monotonic() - t0))
            print(f"[PASS] {name} ({time.monotonic() - t0:.2f}s) - {detail}")
            return True
        except Exception as exc:  # noqa: BLE001
            results.append(ScenarioResult(name, False, str(exc), time.monotonic() - t0))
            print(f"[FAIL] {name} ({time.monotonic() - t0:.2f}s) - {exc}")
            return False

    def api_apply() -> None:
        r = client.post("/api/config/apply", headers=CSRF_HEADERS)
        assert r.status_code == 200, f"config/apply failed: {r.status_code} {r.text}"
        assert r.json().get("ok") is True, f"config/apply returned ok!=true: {r.text}"
        time.sleep(0.8)

    def cookie_header() -> str:
        return "; ".join(f"{k}={v}" for k, v in client.cookies.items())

    # 1. Health, Setup, Auth, CSRF
    def s1_auth() -> str:
        r = wait_until(
            "SimplePBX health + AMI connected",
            lambda: (res := client.get("/api/health")).status_code == 200 and res.json().get("amiConnected") and res,
            timeout=30,
        )
        health = r.json()
        assert health["status"] == "ok", f"Bad health: {health}"

        if health.get("setupRequired"):
            r_no_csrf = client.post(
                "/api/auth/setup",
                json={"username": admin_user, "password": admin_password, "displayName": "Sandbox Admin", "language": "en"},
            )
            assert r_no_csrf.status_code == 403, f"Expected 403 without CSRF, got {r_no_csrf.status_code}"

            r_setup = client.post(
                "/api/auth/setup",
                headers=CSRF_HEADERS,
                json={"username": admin_user, "password": admin_password, "displayName": "Sandbox Admin", "language": "en"},
            )
            assert r_setup.status_code == 201, f"Setup failed: {r_setup.status_code} {r_setup.text}"
        else:
            r_no_csrf = client.post("/api/auth/login", json={"username": admin_user, "password": admin_password})
            assert r_no_csrf.status_code == 403, f"Expected 403 without CSRF, got {r_no_csrf.status_code}"
            r_login = client.post(
                "/api/auth/login",
                headers=CSRF_HEADERS,
                json={"username": admin_user, "password": admin_password},
            )
            assert r_login.status_code == 200, f"Login failed: {r_login.status_code} {r_login.text}"

        r_logout_cookie = cookie_header()
        r_logout = client.post("/api/auth/logout", headers=CSRF_HEADERS)
        assert r_logout.status_code == 200, f"Logout failed: {r_logout.status_code}"

        r_unauth = client.get("/api/extensions")
        assert r_unauth.status_code == 401, f"Expected 401 after logout, got {r_unauth.status_code}"

        # Verify server-side JWT revocation (old cookie must fail after logout).
        r_revoked = httpx.get(f"{base_url}/api/extensions", headers={"Cookie": r_logout_cookie}, timeout=10.0)
        assert r_revoked.status_code == 401, f"Expected 401 for revoked cookie, got {r_revoked.status_code}"

        # Verify CSP header and external SPA static assets with strict MIME types.
        r_root = client.get("/")
        assert r_root.status_code == 200, f"GET / failed: {r_root.status_code}"
        assert "content-security-policy" in {k.lower() for k in r_root.headers.keys()}, "Missing Content-Security-Policy header"
        r_theme = client.get("/theme-init.js")
        assert r_theme.status_code == 200, f"GET /theme-init.js failed: {r_theme.status_code}"
        theme_ct = r_theme.headers.get("content-type", "").lower()
        assert "javascript" in theme_ct, f"Unexpected /theme-init.js content-type: {theme_ct}"
        assert "simplepbx-theme" in r_theme.text, "Unexpected /theme-init.js body"

        asset_urls = sorted(set(re.findall(r'["\'](/assets/[^"\']+\.(?:js|css))["\']', r_root.text)))
        assert asset_urls, "No /assets/*.js or /assets/*.css references found in index.html"
        for asset_url in asset_urls:
            r_asset = client.get(asset_url)
            assert r_asset.status_code == 200, f"GET {asset_url} failed: {r_asset.status_code}"
            asset_ct = r_asset.headers.get("content-type", "").lower()
            expected_ct = "javascript" if asset_url.endswith(".js") else "text/css"
            assert expected_ct in asset_ct, f"Unexpected content-type for {asset_url}: {asset_ct}"
            assert "text/html" not in asset_ct, f"SPA fallback shadowed {asset_url}"

        r_login = client.post(
            "/api/auth/login",
            headers=CSRF_HEADERS,
            json={"username": admin_user, "password": admin_password},
        )
        assert r_login.status_code == 200, f"Re-login failed: {r_login.status_code} {r_login.text}"
        return "health OK, CSRF 403, JWT revocation 401, CSP & theme-init.js 200"

    if not run_scenario("01. Health, Setup-Wizard, Auth & CSRF", s1_auth):
        print("Aborting remaining scenarios because auth failed.")
        return 1

    # 2. Extensions & Config Apply & Diagnostics
    def s2_config_apply() -> str:
        ext_specs = [
            ("100", "Ext Both", "BOTH", False, 15),
            ("101", "Ext Sip", "SIP", False, 15),
            ("102", "Ext VM", "SIP", True, 5),
        ]
        for num, name, ep_type, vm, ring_to in ext_specs:
            pw = secrets.token_urlsafe(16)
            r = client.post(
                "/api/extensions",
                headers=CSRF_HEADERS,
                json={
                    "number": num,
                    "name": name,
                    "password": pw,
                    "endpointType": ep_type,
                    "codecs": "opus,g722,alaw,ulaw",
                    "ringTimeout": ring_to,
                    "voicemailEnabled": vm,
                    "voicemailPin": "1234",
                },
            )
            assert r.status_code == 201, f"Create ext {num} failed: {r.status_code} {r.text}"
            data = r.json()
            assert data.get("password", "") == "", f"Expected masked password on create for ext {num}"
            r_cred = client.get(f"/api/extensions/{data['id']}/credentials")
            assert r_cred.status_code == 200, f"GET /credentials failed for ext {num}: {r_cred.status_code} {r_cred.text}"
            ctx[f"ext{num}"] = data
            ctx[f"pw{num}"] = r_cred.json()["password"]
            assert ctx[f"pw{num}"] == pw, f"Credential mismatch for ext {num}"

        api_apply()
        diag = client.get("/api/system/diagnostics")
        assert diag.status_code == 200, f"Diagnostics failed: {diag.status_code} {diag.text}"
        d = diag.json()
        assert d["amiConnected"] is True, f"AMI not connected: {d}"
        ep_summary = d["pjsipEndpointsSummary"]
        for expected in ("100", "100-webrtc", "101", "102"):
            assert expected in ep_summary, f"Endpoint {expected} missing in diagnostics: {ep_summary}"
        return f"created 100/101/102, Asterisk={d['asteriskVersion'].splitlines()[0]}"

    run_scenario("02. Config Apply & Asterisk Diagnostics", s2_config_apply)

    # 3. SIP Registration & Live Status (REST + WS)
    uas101 = SipUasServer(sipp.local_ip, 5061, media_port=16000)

    def s3_sip_register() -> str:
        ws_events: list[str] = []

        async def run_with_ws() -> None:
            stop = asyncio.Event()
            task = asyncio.create_task(
                test_ws_events_collect(f"{ws_base}/ws/events", cookie_header(), ws_events, stop)
            )
            try:
                await asyncio.sleep(0.5)
                await asyncio.to_thread(sipp.register, "100", ctx["pw100"], 5060, 600)
                await asyncio.to_thread(uas101.register, sipp.asterisk_ip, sipp.asterisk_port, "101", ctx["pw101"], 600)
                await asyncio.to_thread(sipp.register, "102", ctx["pw102"], 5062, 600)
                deadline = time.monotonic() + 15
                while time.monotonic() < deadline:
                    state = client.get("/api/live/state").json()
                    ep_map = {e["number"]: e for e in state["endpoints"]}
                    if all(ep_map.get(n, {}).get("status") == "ONLINE" for n in ("100", "101", "102")):
                        break
                    await asyncio.sleep(0.4)
                else:
                    raise AssertionError(f"Not all endpoints ONLINE: {client.get('/api/live/state').json()['endpoints']}")
            finally:
                stop.set()
                await asyncio.wait_for(task, timeout=5)

        asyncio.run(run_with_ws())
        assert any("state_sync" in m for m in ws_events), f"Missing state_sync on /ws/events: {ws_events[:2]}"
        assert any("endpoint_update" in m or "ONLINE" in m for m in ws_events), "Missing endpoint ONLINE event on WS"
        # Unregister 102 immediately so ring-group HUNT and voicemail scenarios hit CHANUNAVAIL quickly.
        sipp.register("102", ctx["pw102"], 5062, 0)
        return f"100/101/102 ONLINE via REST + WS ({len(ws_events)} events)"

    run_scenario("03. SIP Registration & Live Status (REST + WS)", s3_sip_register)

    # 4. Internal Call (100 -> 101) + Active Call + CDR
    def s4_internal_call() -> str:
        uas101.reset_counters(accept_calls=True)
        uac = sipp.start_uac("uac_call.xml", "100", ctx["pw100"], "101", 5070, media_port=17000, extra_keys={"hold_ms": "3500"})
        try:
            active = wait_until(
                "active call in /api/live/state",
                lambda: [c for c in client.get("/api/live/state").json()["activeCalls"] if c["callerIdNum"] == "100" or c["extension"] == "101"],
                timeout=10,
                interval=0.25,
            )
            sipp.wait_proc(uac, "UAC 100->101", "uac_call.xml", 5070)
        finally:
            if uac.poll() is None:
                uac.kill()
                uac.communicate()

        inv, ans = uas101.counts()
        assert ans >= 1, f"Expected 101 UAS to answer, got invites={inv} answered={ans}"
        cdr = wait_until(
            "ANSWERED INTERNAL CDR 100->101",
            lambda: [
                item for item in client.get("/api/cdrs", params={"direction": "INTERNAL", "disposition": "ANSWERED"}).json()["items"]
                if item["src"] == "100" and item["dst"] == "101"
            ],
            timeout=10,
        )
        return f"active={len(active)} chan(s), answered={ans}, CDR id={cdr[0]['id']} billsec={cdr[0]['billsec']}s"

    run_scenario("04. Internal Call (100 -> 101) + Active Call + CDR", s4_internal_call)

    # 5. Echo Test (*43)
    def s5_echo() -> str:
        uac = sipp.start_uac("uac_call.xml", "100", ctx["pw100"], "*43", 5070, media_port=17004, extra_keys={"hold_ms": "1500"})
        sipp.wait_proc(uac, "UAC 100->*43", "uac_call.xml", 5070)
        return "*43 answered and cleanly terminated"

    run_scenario("05. Echo Test (*43)", s5_echo)

    # 6. Ring Group (600) RING_ALL & HUNT
    def s6_ring_group() -> str:
        r = client.post(
            "/api/ring-groups",
            headers=CSRF_HEADERS,
            json={
                "number": "600",
                "name": "Sandbox RG",
                "strategy": "RING_ALL",
                "memberExtensionIds": [ctx["ext101"]["id"]],
                "ringTimeout": 10,
                "failoverDest": {"type": "BUSY"},
            },
        )
        assert r.status_code == 201, f"Create ring group failed: {r.status_code} {r.text}"
        rg_id = r.json()["id"]
        api_apply()

        # RING_ALL -> 101 answers
        uas101.reset_counters(accept_calls=True)
        uac = sipp.start_uac("uac_call.xml", "100", ctx["pw100"], "600", 5070, media_port=17008, extra_keys={"hold_ms": "1200"})
        sipp.wait_proc(uac, "UAC RG RING_ALL", "uac_call.xml", 5070)
        assert uas101.counts()[1] >= 1, f"Expected 101 to answer RING_ALL: {uas101.counts()}"

        # HUNT [102 (offline), 101 (online)] -> fails over to 101
        r_upd = client.put(
            f"/api/ring-groups/{rg_id}",
            headers=CSRF_HEADERS,
            json={
                "number": "600",
                "name": "Sandbox RG",
                "strategy": "HUNT",
                "memberExtensionIds": [ctx["ext102"]["id"], ctx["ext101"]["id"]],
                "ringTimeout": 10,
                "failoverDest": {"type": "BUSY"},
            },
        )
        assert r_upd.status_code == 200, f"Update ring group failed: {r_upd.status_code} {r_upd.text}"
        api_apply()

        uas101.reset_counters(accept_calls=True)
        uac2 = sipp.start_uac("uac_call.xml", "100", ctx["pw100"], "600", 5070, media_port=17010, extra_keys={"hold_ms": "1200"})
        sipp.wait_proc(uac2, "UAC RG HUNT", "uac_call.xml", 5070)
        assert uas101.counts()[1] >= 1, f"Expected 101 to answer HUNT failover: {uas101.counts()}"
        return "RING_ALL answered, HUNT failed over 102->101"

    run_scenario("06. Ring Group (600) RING_ALL & HUNT", s6_ring_group)

    # 7. Audio Upload (ffmpeg) + IVR (500) with real DTMF
    def s7_ivr_dtmf() -> str:
        wav_path = f"{MEDIA_DIR}/ivr_greeting.wav"
        ff = run_cmd([
            "ffmpeg", "-y", "-f", "lavfi", "-i", "sine=frequency=440:duration=2",
            "-ar", "16000", "-ac", "1", wav_path,
        ])
        assert ff.returncode == 0, f"ffmpeg greeting failed: {ff.stderr}"

        with open(wav_path, "rb") as f:
            r_audio = client.post(
                "/api/audio",
                headers=CSRF_HEADERS,
                data={"name": "Sandbox IVR Greeting", "category": "ANNOUNCEMENT"},
                files={"file": ("ivr_greeting.wav", f, "audio/wav")},
            )
        assert r_audio.status_code == 201, f"Audio upload failed: {r_audio.status_code} {r_audio.text}"
        audio_dto = r_audio.json()
        assert audio_dto["durationSeconds"] >= 1, f"Unexpected audio duration: {audio_dto}"

        r_ivr = client.post(
            "/api/ivrs",
            headers=CSRF_HEADERS,
            json={
                "number": "500",
                "name": "Sandbox IVR",
                "greetingAudioId": audio_dto["id"],
                "timeoutSeconds": 5,
                "maxRetries": 2,
                "options": [{"digit": "1", "destination": {"type": "EXTENSION", "id": ctx["ext101"]["id"]}}],
            },
        )
        assert r_ivr.status_code == 201, f"Create IVR failed: {r_ivr.status_code} {r_ivr.text}"
        api_apply()

        uas101.reset_counters(accept_calls=True)
        uac = sipp.start_uac(
            "uac_dtmf.xml", "100", ctx["pw100"], "500", 5070, media_port=17012,
            extra_keys={"dtmf_digit": "1", "hold_ms": "2000"},
        )
        sipp.wait_proc(uac, "UAC IVR DTMF 1", "uac_dtmf.xml", 5070)
        assert uas101.counts()[1] >= 1, f"Expected DTMF 1 to route to 101: {uas101.counts()}"
        return f"audio id={audio_dto['id']} ({audio_dto['durationSeconds']}s), DTMF 1 routed to 101"

    run_scenario("07. Audio Upload (ffmpeg) + IVR (500) DTMF", s7_ivr_dtmf)

    # 8. Voicemail Recording & Web Retrieval (102)
    def s8_voicemail() -> str:
        ulaw_path = f"{MEDIA_DIR}/voicemail_test.ulaw"
        ff = run_cmd([
            "ffmpeg", "-y", "-f", "lavfi", "-i", "sine=frequency=600:duration=24",
            "-ar", "8000", "-ac", "1", "-f", "mulaw", ulaw_path,
        ])
        assert ff.returncode == 0, f"ffmpeg ulaw failed: {ff.stderr}"

        # Asterisk's unavailable greeting + beep lasts ~11s, so hold 22s to record >8s past minsecs=3.
        uac = sipp.start_uac(
            "uac_voicemail.xml", "100", ctx["pw100"], "102", 5070, media_port=17014,
            extra_keys={"hold_ms": "22000"},
            recv_timeout_ms=35000,
        )
        sipp.wait_proc(uac, "UAC Voicemail 102", "uac_voicemail.xml", 5070, timeout=45)

        msgs = wait_until(
            "voicemail message in 102/INBOX",
            lambda: client.get("/api/voicemail", params={"mailbox": "102", "folder": "INBOX"}).json(),
            timeout=10,
        )
        msg_id = msgs[0]["msgId"]
        r_wav = client.get(f"/api/voicemail/102/INBOX/{msg_id}/audio")
        assert r_wav.status_code == 200, f"VM audio GET failed: {r_wav.status_code}"
        assert r_wav.content[:4] == b"RIFF" and r_wav.content[8:12] == b"WAVE", "VM audio is not valid RIFF/WAVE"
        wav_len = len(r_wav.content)

        r_move = client.post(f"/api/voicemail/102/INBOX/{msg_id}/move", headers=CSRF_HEADERS, json={"targetFolder": "Old"})
        assert r_move.status_code == 200, f"VM move failed: {r_move.status_code} {r_move.text}"
        moved = r_move.json()
        assert moved["folder"] == "Old", f"Expected folder=Old, got {moved}"

        r_del = client.delete(f"/api/voicemail/102/Old/{moved['msgId']}", headers=CSRF_HEADERS)
        assert r_del.status_code == 200, f"VM delete failed: {r_del.status_code} {r_del.text}"
        remaining = client.get("/api/voicemail", params={"mailbox": "102"}).json()
        assert remaining == [], f"Expected empty VM list after delete, got {remaining}"
        return f"recorded {msg_id} ({wav_len}B WAV), moved to Old, deleted"

    run_scenario("08. Voicemail Recording & Web Retrieval (102)", s8_voicemail)

    # 9. Time Condition & Manual Override
    def s9_time_condition() -> str:
        r_tc = client.post(
            "/api/time-conditions",
            headers=CSRF_HEADERS,
            json={
                "name": "Sandbox TC",
                "useHolidays": False,
                "manualOverride": "FORCE_OPEN",
                "matchDest": {"type": "EXTENSION", "id": ctx["ext101"]["id"]},
                "noMatchDest": {"type": "BUSY"},
            },
        )
        assert r_tc.status_code == 201, f"Create TC failed: {r_tc.status_code} {r_tc.text}"
        tc_id = r_tc.json()["id"]

        r_ivr = client.post(
            "/api/ivrs",
            headers=CSRF_HEADERS,
            json={
                "number": "501",
                "name": "TC Entry IVR",
                "timeoutSeconds": 2,
                "maxRetries": 1,
                "timeoutDest": {"type": "TIME_CONDITION", "id": tc_id},
            },
        )
        assert r_ivr.status_code == 201, f"Create TC IVR failed: {r_ivr.status_code} {r_ivr.text}"
        api_apply()

        # FORCE_OPEN -> IVR answers (500ms), times out after 2s, enters TC -> 101 answers
        uas101.reset_counters(accept_calls=True)
        uac_open = sipp.start_uac("uac_call.xml", "100", ctx["pw100"], "501", 5070, media_port=17016, extra_keys={"hold_ms": "4000"})
        sipp.wait_proc(uac_open, "UAC TC FORCE_OPEN", "uac_call.xml", 5070)
        assert uas101.counts()[1] >= 1, f"Expected 101 to answer under FORCE_OPEN: {uas101.counts()}"

        # FORCE_CLOSED -> IVR answers (500ms), times out after 2s, enters TC -> Busy(5)
        r_ov = client.patch(f"/api/time-conditions/{tc_id}/override", headers=CSRF_HEADERS, json={"manualOverride": "FORCE_CLOSED"})
        assert r_ov.status_code == 200, f"Override TC failed: {r_ov.status_code} {r_ov.text}"
        api_apply()

        uas101.reset_counters(accept_calls=True)
        uac_closed = sipp.start_uac("uac_wait_bye.xml", "100", ctx["pw100"], "501", 5070, media_port=17018, recv_timeout_ms=15000)
        sipp.wait_proc(uac_closed, "UAC TC FORCE_CLOSED wait BYE", "uac_wait_bye.xml", 5070, timeout=20)
        assert uas101.counts()[0] == 0, f"101 should NOT have been invited under FORCE_CLOSED: {uas101.counts()}"
        return "FORCE_OPEN routed to 101; FORCE_CLOSED bypassed 101 and executed BUSY branch"

    run_scenario("09. Time Condition & Manual Override", s9_time_condition)

    # 10. Queue (710; 700-709 are reserved for Call Parking)
    def s10_queue() -> str:
        r_q = client.post(
            "/api/queues",
            headers=CSRF_HEADERS,
            json={
                "number": "710",
                "name": "Sandbox Queue",
                "strategy": "ringall",
                "memberTimeout": 15,
                "maxWaitSeconds": 30,
                "members": [{"extensionId": ctx["ext101"]["id"], "penalty": 0}],
            },
        )
        assert r_q.status_code == 201, f"Create queue failed: {r_q.status_code} {r_q.text}"
        q_id = r_q.json()["id"]
        api_apply()

        uas101.reset_counters(accept_calls=True)
        uac = sipp.start_uac("uac_call.xml", "100", ctx["pw100"], "710", 5070, media_port=17020, extra_keys={"hold_ms": "2500"})
        sipp.wait_proc(uac, "UAC Queue 710", "uac_call.xml", 5070)
        assert uas101.counts()[1] >= 1, f"Expected agent 101 to answer queue 710: {uas101.counts()}"

        q_name = f"queue-{q_id}"
        state = client.get("/api/live/state").json()
        q_names = [q["queueName"] for q in state["queues"]]

        r_pause = client.post(f"/api/queues/{q_id}/members/101/pause", headers=CSRF_HEADERS, json={"paused": True})
        assert r_pause.status_code == 200, f"QueuePause(true) failed: {r_pause.status_code} {r_pause.text}"
        r_unpause = client.post(f"/api/queues/{q_id}/members/101/pause", headers=CSRF_HEADERS, json={"paused": False})
        assert r_unpause.status_code == 200, f"QueuePause(false) failed: {r_unpause.status_code} {r_unpause.text}"
        return f"710 answered by agent 101, pause/unpause OK (live queues={q_names}, expected={q_name})"

    run_scenario("10. Queue (710)", s10_queue)

    # 11. Conference (800) + Live Moderation
    def s11_conference() -> str:
        r_c = client.post(
            "/api/conferences",
            headers=CSRF_HEADERS,
            json={"number": "800", "name": "Sandbox Conf", "maxMembers": 10},
        )
        assert r_c.status_code == 201, f"Create conference failed: {r_c.status_code} {r_c.text}"
        conf_id = r_c.json()["id"]
        conf_name = f"conf-{conf_id}"
        api_apply()

        p100 = sipp.start_uac("uac_wait_bye.xml", "100", ctx["pw100"], "800", 5070, media_port=17022, recv_timeout_ms=20000)
        p101 = sipp.start_uac("uac_wait_bye.xml", "101", ctx["pw101"], "800", 5071, media_port=17024, recv_timeout_ms=20000)
        try:
            conf_members = wait_until(
                f"2 members in {conf_name}",
                lambda: next(
                    (c["members"] for c in client.get("/api/live/state").json()["conferences"] if c["conference"] == conf_name and len(c["members"]) == 2),
                    None,
                ),
                timeout=15,
            )
            target_member = next((m for m in conf_members if m["callerIdNum"] == "101"), conf_members[0])
            target_chan = target_member["channel"]
            other_chan = next(m["channel"] for m in conf_members if m["channel"] != target_chan)

            r_mute = client.post(f"/api/conferences/800/mute", headers=CSRF_HEADERS, json={"channel": target_chan, "muted": True})
            assert r_mute.status_code == 200, f"Mute failed: {r_mute.status_code} {r_mute.text}"

            wait_until(
                "participant muted=true",
                lambda: any(
                    m["channel"] == target_chan and m["muted"]
                    for c in client.get("/api/live/state").json()["conferences"]
                    if c["conference"] == conf_name
                    for m in c["members"]
                ),
                timeout=10,
            )

            r_kick = client.post(f"/api/conferences/800/kick", headers=CSRF_HEADERS, json={"channel": target_chan})
            assert r_kick.status_code == 200, f"Kick failed: {r_kick.status_code} {r_kick.text}"

            wait_until(
                "participant count dropped to 1",
                lambda: next(
                    (len(c["members"]) == 1 for c in client.get("/api/live/state").json()["conferences"] if c["conference"] == conf_name),
                    False,
                ),
                timeout=10,
            )
            client.post(f"/api/conferences/800/kick", headers=CSRF_HEADERS, json={"channel": other_chan})
            sipp.wait_proc(p100, "Conf 100", "uac_wait_bye.xml", 5070, timeout=10)
            sipp.wait_proc(p101, "Conf 101", "uac_wait_bye.xml", 5071, timeout=10)
        finally:
            for p in (p100, p101):
                if p.poll() is None:
                    p.kill()
                    p.communicate()
        return f"{conf_name}: 2 joined, muted=true verified, kicked cleanly"

    run_scenario("11. Conference (800) + Live Mute/Kick", s11_conference)

    # 12. Mock SIP Provider Trunk (Register, Outbound & Inbound)
    def s12_trunk() -> str:
        # Resolve mock provider hostname to IPv4 so PJProject skips Docker 127.0.0.11 AAAA/EDNS quirk.
        mock_ip = resolve_ip(mock_host)
        r_trk = client.post(
            "/api/trunks",
            headers=CSRF_HEADERS,
            json={
                "name": "Mock Provider",
                "providerPreset": "generic",
                "authMode": "REGISTRATION",
                "host": mock_ip,
                "port": 5060,
                "transport": "udp",
                "username": mock_trunk_user,
                "password": mock_trunk_secret,
                "matchHosts": mock_ip,
                "codecs": "g722,alaw,ulaw",
            },
        )
        assert r_trk.status_code == 201, f"Create trunk failed: {r_trk.status_code} {r_trk.text}"
        trunk_id = r_trk.json()["id"]

        r_out = client.post(
            "/api/routes/outbound",
            headers=CSRF_HEADERS,
            json={"name": "Mock Outbound", "dialPattern": "_030.", "trunkIds": [trunk_id], "priority": 10},
        )
        assert r_out.status_code == 201, f"Create outbound route failed: {r_out.status_code} {r_out.text}"

        r_in = client.post(
            "/api/routes/inbound",
            headers=CSRF_HEADERS,
            json={
                "name": "Mock Inbound",
                "trunkId": trunk_id,
                "didPattern": "49301234567",
                "destination": {"type": "EXTENSION", "id": ctx["ext101"]["id"]},
                "priority": 10,
            },
        )
        assert r_in.status_code == 201, f"Create inbound route failed: {r_in.status_code} {r_in.text}"
        api_apply()

        wait_until(
            "trunk Registered",
            lambda: any(
                t["trunkId"] == trunk_id and "registered" in t["status"].lower()
                for t in client.get("/api/live/state").json()["trunks"]
            ),
            timeout=20,
        )

        # Outbound call: 100 -> 030999999
        uac_out = sipp.start_uac("uac_call.xml", "100", ctx["pw100"], "030999999", 5070, media_port=17026, extra_keys={"hold_ms": "2000"})
        sipp.wait_proc(uac_out, "Outbound 030999999", "uac_call.xml", 5070)

        out_cdr = wait_until(
            "OUTBOUND ANSWERED CDR",
            lambda: [
                item for item in client.get("/api/cdrs", params={"direction": "OUTBOUND", "disposition": "ANSWERED"}).json()["items"]
                if item["dst"] == "030999999"
            ],
            timeout=10,
        )

        # Inbound call: mock-sip-provider AMI Originate -> DID 49301234567 -> 101 UAS
        uas101.reset_counters(accept_calls=True)
        ami_originate(mock_host, 5038, mock_ami_user, mock_ami_secret, "49301234567")
        wait_until("101 UAS to answer inbound call", lambda: uas101.counts()[1] >= 1, timeout=15)

        in_cdr = wait_until(
            "INBOUND ANSWERED CDR",
            lambda: [
                item for item in client.get("/api/cdrs", params={"direction": "INBOUND", "disposition": "ANSWERED"}).json()["items"]
            ],
            timeout=15,
        )
        return f"trunk Registered, outbound cdr={out_cdr[0]['id']}, inbound cdr={in_cdr[0]['id']}"

    run_scenario("12. Mock SIP Trunk (Register, Outbound, Inbound)", s12_trunk)

    # 13. WebRTC Endpoint & /ws/sip Proxy
    def s13_webrtc_ws() -> str:
        r_cfg = client.get(f"/api/extensions/{ctx['ext100']['id']}/webrtc-config")
        assert r_cfg.status_code == 200, f"webrtc-config failed: {r_cfg.status_code} {r_cfg.text}"
        cfg = r_cfg.json()
        assert cfg["authUsername"] == "100-webrtc", f"Unexpected authUsername: {cfg}"
        assert cfg["wsPath"] == "/ws/sip", f"Unexpected wsPath: {cfg}"

        status_line = asyncio.run(
            test_webrtc_ws_register(
                f"{ws_base}{cfg['wsPath']}",
                cookie_header(),
                cfg["authUsername"],
                cfg["password"],
                cfg["domain"],
            )
        )
        return f"100-webrtc registered via /ws/sip proxy ({status_line})"

    run_scenario("13. WebRTC Endpoint & /ws/sip Proxy", s13_webrtc_ws)

    # 14. Auth Rate-Limit (run LAST so earlier tests are unaffected)
    def s14_rate_limit() -> str:
        statuses: list[int] = []
        for i in range(15):
            r = client.post(
                "/api/auth/login",
                headers=CSRF_HEADERS,
                json={"username": admin_user, "password": f"wrong-password-{i}"},
            )
            statuses.append(r.status_code)
            if r.status_code == 429:
                return f"got HTTP 429 on attempt #{i + 1} (statuses={statuses})"
        raise AssertionError(f"Expected HTTP 429 within 15 failed logins, got {statuses}")

    run_scenario("14. Auth Rate-Limit (HTTP 429)", s14_rate_limit)
    uas101.close()

    print("\n=== SUMMARY ===")
    passed = sum(1 for r in results if r.passed)
    failed = len(results) - passed
    for r in results:
        print(f"  [{'PASS' if r.passed else 'FAIL'}] {r.name} ({r.duration:.2f}s)")
    print(f"\nTotal: {passed}/{len(results)} passed, {failed} failed")
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
