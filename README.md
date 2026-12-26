<div align="center">

# SimplePBX

**A clean, minimalist VoIP PBX built on Asterisk 22 LTS — without the FreePBX complexity.**

[![Asterisk 22 LTS](https://img.shields.io/badge/Asterisk-22.11%20LTS-F47B20?logo=asterisk&logoColor=white)](https://www.asterisk.org/)
[![Kotlin & Ktor](https://img.shields.io/badge/Kotlin-2.3%20%7C%20Ktor%203.6-7F52FF?logo=kotlin&logoColor=white)](https://ktor.io/)
[![Vue 3 & Tailwind v4](https://img.shields.io/badge/Vue-3.5%20%7C%20Tailwind%20v4-4FC08D?logo=vuedotjs&logoColor=white)](https://vuejs.org/)
[![Docker Compose](https://img.shields.io/badge/Docker-Compose-2496ED?logo=docker&logoColor=white)](https://docs.docker.com/compose/)
[![GHCR](https://img.shields.io/badge/Registry-GHCR-181717?logo=github&logoColor=white)](https://ghcr.io/)

[Features](#features) · [Quick Start](#quick-start) · [Deployment](#deployment) · [Configuration](#configuration) · [Architecture](#architecture) · [Testing](#development--testing) · [Security](#security)

</div>

---

## Why SimplePBX?

Most self-hosted PBX systems are either overwhelmingly complex (FreePBX) or brittle and half-finished. **SimplePBX** gives you a single, fast, PJSIP-only admin console backed by a deterministic Asterisk config compiler, real-time AMI events, and a built-in WebRTC softphone:

- **PJSIP-only (`chan_pjsip`)** — clean, modern Asterisk 22.11.0 LTS with zero legacy `chan_sip` baggage.
- **Deterministic config compiler** — SQLite is the single source of truth; SimplePBX atomically writes readable `*_simplepbx.conf` files and reloads only the affected Asterisk modules.
- **Zero polling** — native Kotlin Coroutines AMI client streams endpoints, trunks, calls, queues, conferences, and CDRs over WebSockets.
- **No certificate headaches for WebRTC** — Ktor proxies Asterisk's SIP WebSocket over `/ws/sip` on the same origin as the web UI.
- **Minimalist Light & Dark UI** — Neutral-Zinc interface with `Inter` + `JetBrains Mono` (`tabular-nums`), fully localized in **English** and **German**.

## Features

### Telephony & Routing
- **SIP Trunks & Provider Presets** — 1-click presets for Telekom, sipgate, easybell, 1&1, FRITZ!Box, Generic SIP (`REGISTRATION`), and `IP_AUTH`, supporting UDP, TCP, and verified TLS (port `5061`).
- **Extensions (`SIP` / `WEBRTC` / `BOTH`)** — run desk phones and the browser softphone in parallel on the same extension, with BLF hints, call/pickup groups (`*8`, `**<ext>`), DND (`*78`/`*79`), call forwarding (`*72`/`*73`), echo test (`*43`), and call parking (`700–709`).
- **Inbound & Outbound Routing** — priority-ordered DID/CID filters, dial patterns, strip/prepend rules, caller ID overrides, and multi-trunk failover.
- **Uniform Destinations** — reuse a single typed destination picker across routes, ring groups, IVRs, time conditions, queues, and call forwards.

### Call Handling & Media
- **Ring Groups** — `RING_ALL`, `HUNT`, `MEMORY_HUNT`, and `RANDOM` strategies with custom MoH and failover targets.
- **IVR Menus** — visual keypad editor (`0–9`, `*`, `#`), greeting/invalid/timeout prompts, retries, and optional direct-dial.
- **Time Conditions & Holidays** — reusable weekday time groups, nationwide German holiday presets, and 1-click `Auto` / `Force Open` / `Force Closed` overrides.
- **Call Queues** — static/dynamic agents, penalties, wrap-up time, max wait, live caller overview, and agent pause/resume.
- **Conferences (`ConfBridge`)** — user/admin PINs, wait-for-admin, start-muted, and live participant mute/kick via AMI.
- **Voicemail** — per-extension mailboxes, browser playback, download, move (`INBOX`/`Old`), and delete, plus phone access (`*97`/`*98`).
- **Audio & Music-on-Hold** — drag-and-drop uploads automatically transcoded via FFmpeg into Asterisk-ready `.sln16` + `.wav`, plus custom MoH classes.

### Operations & UX
- **Built-in WebRTC Softphone** — persistent JsSIP drawer with extension selector, dialpad, in-call DTMF, mute, hold, timer, and global incoming-call banner.
- **Live Dashboard & Call Log (CDR)** — real-time WebSocket status updates, live call hangup, SQL-filtered CDR history, and formula-safe CSV export.
- **Config Preview, Export & Backup** — redacted live config preview, 1-click `.tar.gz` export for native Linux Asterisk, diagnostics, and hot SQLite + audio backup/restore (`VACUUM INTO`).
- **Setup Wizard, Dark Mode & i18n** — 3-step first-run wizard, zero-flash Light/Dark/System theme, and switchable `DE`/`EN` UI.

## Quick Start

### 1. Create `.env` and generate a strong AMI secret

```bash
git clone https://github.com/<owner>/simplepbx.git
cd simplepbx
cp .env.example .env
sed -i "s|^ASTERISK_AMI_SECRET=.*|ASTERISK_AMI_SECRET=$(openssl rand -hex 32)|" .env
```

> `SIMPLEPBX_JWT_SECRET` can stay blank — SimplePBX automatically generates a CSPRNG secret and stores it at `/data/jwt.secret` (`0600`).

### 2. Build and start

```bash
docker compose up -d --build
```

### 3. Open the Setup Wizard

Visit **`http://127.0.0.1:8080`** to create your admin account, configure network/NAT settings, and optionally seed demo extensions (`100` & `101` in `BOTH` mode).

<details>
<summary><strong>Using prebuilt GHCR images</strong></summary>

The GitHub Actions pipeline publishes both `linux/amd64` images to GHCR after passing backend tests, frontend checks, and the full 14-scenario live SIP sandbox E2E suite:

- `ghcr.io/<owner>/simplepbx:latest`
- `ghcr.io/<owner>/simplepbx-asterisk:latest`

Replace `build: .` and `build: ./docker/asterisk` in `docker-compose.yml` (or an override file) with the corresponding `image:` lines.

</details>

## Deployment

### Behind a Reverse Proxy (Dokploy, Traefik, Caddy, nginx)

`simplepbx` binds to `127.0.0.1:8080` by default. Put a TLS-terminating reverse proxy in front of port `8080` (with WebSocket forwarding enabled for `/ws/events` and `/ws/sip`), and set:

```env
SIMPLEPBX_COOKIE_SECURE=true
SIMPLEPBX_TRUST_FORWARDED_HEADERS=true
SIMPLEPBX_PUBLIC_ORIGINS=https://pbx.example.com
SIMPLEPBX_SETUP_TOKEN=<random-bootstrap-token>
```

> [!IMPORTANT]
> If deploying on **Dokploy / Traefik** (note: `SIMPLEPBX_TRUST_FORWARDED_HEADERS` should be passed into the `simplepbx` service environment in your compose override), attach **only** `simplepbx` to `dokploy-network` and remove its `ports:` mapping. Keep `asterisk` on the stack's private `default` network with only SIP/RTP ports published (`5060/udp`, `5060/tcp`, `5061/tcp`, `10000-10199/udp`), and set your server's public IPv4 as **External IP** under **Settings → Network/NAT** to prevent one-way audio.

### Host Network Mode (LAN / Large RTP Ranges)

On Linux hosts where you want to avoid Docker NAT/conntrack for SIP/RTP (e.g., local FRITZ!Box or desk phones):

```bash
cp docker-compose.override.example.yml docker-compose.override.yml
docker compose up -d
```

> **Firewall note:** In `network_mode: host`, `AMI_BIND_ADDR` is pinned to `127.0.0.1` in the override example. Make sure TCP ports `8088` and `8089` are firewalled to loopback/reverse-proxy only.

### Export to Native Linux Asterisk

SimplePBX works with a standard Linux Asterisk 22 installation too:

1. Download the bundle from **Settings → Config Preview → Export** (`.tar.gz`).
2. Extract into `/etc/asterisk/simplepbx/` (`chown asterisk:asterisk`, `chmod 660`).
3. Add `#include simplepbx/<name>_simplepbx.conf` to each base file (`pjsip.conf`, `extensions.conf`, `queues.conf`, `voicemail.conf`, `musiconhold.conf`, `confbridge.conf`, `rtp.conf`, `http.conf`, `res_parking.conf`) — reference templates live in [`docker/asterisk/base-config/`](docker/asterisk/base-config/).
4. Run `asterisk -rx "core reload"`.

## Configuration

### Environment Variables

| Variable | Default | Description |
|---|---|---|
| `ASTERISK_AMI_SECRET` | *(required)* | Shared AMI secret (min. 16 chars, 32+ recommended; `change-me*` rejected). |
| `ASTERISK_AMI_USER` | `simplepbx` | AMI username written to `manager.conf`. |
| `SIMPLEPBX_PORT` | `8080` | Web UI, REST API, and WebSocket port. |
| `SIMPLEPBX_BIND_ADDR` | `127.0.0.1` | Host interface to publish `SIMPLEPBX_PORT` on (bridge mode). |
| `SIMPLEPBX_JWT_SECRET` | *(auto)* | Optional JWT HMAC secret (min. 32 chars). Auto-generated if left empty. |
| `SIMPLEPBX_COOKIE_SECURE` | `false` | Set `true` when serving over HTTPS. |
| `SIMPLEPBX_TRUST_FORWARDED_HEADERS` | `false` | Set `true` behind a trusted reverse proxy (pass into Compose manually). |
| `SIMPLEPBX_PUBLIC_ORIGINS` | *(empty)* | Comma-separated allowed origins for CSRF & WebSocket checks. |
| `SIMPLEPBX_SETUP_TOKEN` | *(empty)* | Optional one-time token required by `POST /api/auth/setup`. |
| `SIMPLEPBX_RATE_LIMIT_MAX` | `10` | Max auth attempts per minute before returning HTTP `429`. |
| `ASTERISK_CERT_CN` | `simplepbx.local` | Common Name for Asterisk's self-signed TLS/DTLS certificate. |
| `TZ` | `Europe/Berlin` | Container timezone (used for time conditions and logs). |

### Ports

| Port | Protocol | Purpose | Exposed (Bridge Default) |
|---|---|---|---|
| `8080` | TCP | SimplePBX UI, REST API, `/ws/events`, `/ws/sip` | `127.0.0.1:8080` |
| `5060` | UDP / TCP | SIP signaling (`chan_pjsip`) | `0.0.0.0:5060` |
| `5061` | TCP | SIP-TLS signaling (`chan_pjsip`) | `0.0.0.0:5061` |
| `10000–10199` | UDP | RTP / SRTP media | `0.0.0.0:10000-10199` |
| `5038` | TCP | Asterisk AMI | **Internal only** |
| `8088` / `8089` | TCP | Asterisk HTTP/WS & HTTPS/WSS | **Internal only** |

## Architecture

```text
Browser / Deskphone / SIP Provider
   │  HTTP/WS (127.0.0.1:8080 via TLS proxy)      SIP/TLS/SRTP/RTP (5060, 5061, 10000-10199)
   ▼                                              ▼
┌────────────────────────────┐  shared volumes  ┌──────────────────────────────┐
│  simplepbx (non-root)      │◄────────────────►│  asterisk (Asterisk 22 LTS)  │
│  Kotlin / Ktor + Vue 3 SPA │   AMI (5038)     │  PJSIP, SRTP, Opus, WebRTC   │
│  SQLite WAL, FFmpeg, Proxy │   HTTP/WS (8088) │  Alpine 3.25 · UID 100/101   │
└────────────────────────────┘                  └──────────────────────────────┘
```

| Component | Stack |
|---|---|
| **Backend** (`backend/`) | Kotlin 2.3.21, Ktor 3.6.3 (Netty), Exposed 1.6.2, SQLite WAL (HikariCP), Gradle 8.14.2, JDK 21 |
| **Frontend** (`frontend/`) | Vue 3.5, TypeScript, Vite, Tailwind CSS v4, Pinia, Vue Router, `vue-i18n`, JsSIP, Vitest |
| **PBX** (`docker/asterisk/`) | Alpine 3.25, Asterisk 22.11.0 LTS, `chan_pjsip`, `res_srtp`, `codec_opus_open_source` |
| **Sandbox** (`sandbox/`) | Mock SIP provider (Asterisk 22), SIPp v3.7.7, Python (`httpx`, `websockets`), FFmpeg |
| **CI / CD** (`.github/workflows/`) | GitHub Actions CI + reusable test gate before GHCR publish |

## Development & Testing

### Backend (JDK 21)

```bash
cd backend
./gradlew test buildFatJar --no-daemon
```

> Locally you can also run Gradle inside `eclipse-temurin:21-jdk` if another JDK is installed on your machine.

### Frontend (Node 24)

```bash
cd frontend
npm ci
npm run type-check
npm run test:unit
npm run build
```

### Live SIP Sandbox (14 E2E Scenarios)

The sandbox spins up a real mock SIP provider and exercises auth/CSRF/JWT revocation, config apply (`transport-tls`), SIP registration, live calls & CDRs, echo test (`*43`), ring groups (`RING_ALL` & `HUNT`), FFmpeg upload + IVR DTMF, voicemail record/stream/move/delete, time-condition overrides, queues + `QueuePause`, conference mute/kick, trunk registration + outbound/inbound calls, WebRTC `/ws/sip` proxy registration, and HTTP `429` rate limiting:

```bash
export ASTERISK_AMI_SECRET="$(openssl rand -hex 32)"
export MOCK_TRUNK_SECRET="$(openssl rand -hex 32)"
export MOCK_AMI_SECRET="$(openssl rand -hex 32)"

docker compose -p simplepbx-sandbox -f docker-compose.yml -f docker-compose.sandbox.yml --profile runner \
  up -d --build --wait asterisk mock-sip-provider simplepbx

docker compose -p simplepbx-sandbox -f docker-compose.yml -f docker-compose.sandbox.yml --profile runner \
  run --rm --build sip-sandbox-runner

docker compose -p simplepbx-sandbox -f docker-compose.yml -f docker-compose.sandbox.yml --profile runner down -v
```

## Security

- **Hardened containers**: `no-new-privileges:true`, `cap_drop: [ALL]` (`simplepbx` runs non-root with a read-only `0440` `root:asterisk` JAR and no access to `/etc/asterisk/keys`).
- **No default credentials**: Compose refuses to start without `ASTERISK_AMI_SECRET`; placeholder `change-me*` values and short secrets are rejected on startup.
- **Minimal Asterisk surface**: `app_system.so`, `app_tryexec.so`, `func_shell.so`, and `func_env.so` are disabled via `noload`; `live_dangerously = no`; AMI write privileges are restricted to `system,call,agent,command,reporting`; TLS trunk connections verify server certificates against the system CA bundle.
- **Symlink & atomic file safety**: TLS keys and `manager.conf` are created inside root-only `mktemp -d` directories; symlinks in shared volumes abort startup.
- **Web, API & media hardening**: strict `AsteriskSanitizer` validation, `X-SimplePBX-CSRF: 1` + origin checks (including WebSockets), server-side JWT revocation (`token_version`), auth rate limiting, strict CSP (no inline scripts), masked credentials in API responses and config previews, `NOFOLLOW_LINKS` on voicemail/backup operations, and protocol/format-whitelisted FFmpeg transcoding.
- **CI-gated releases**: GHCR images are published only after backend tests, frontend checks, and all 14 live SIP sandbox E2E scenarios pass.

## Repository Layout

```text
simplepbx/
├── backend/                   # Kotlin / Ktor API, AMI client, config compiler, tests
├── frontend/                  # Vue 3 + Tailwind v4 UI, i18n (DE/EN), JsSIP softphone
├── docker/asterisk/           # Asterisk 22 LTS image, entrypoint, base configs
├── sandbox/                   # Mock SIP provider & SIPp/Python E2E runner
├── .github/workflows/         # CI test gate & GHCR image publishing
├── Dockerfile                 # Multi-stage SimplePBX image
├── docker-compose.yml         # Default Compose stack
├── docker-compose.sandbox.yml # Sandbox E2E Compose overlay
└── docker-compose.override.example.yml
```
