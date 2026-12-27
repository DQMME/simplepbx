<div align="center">

# SimplePBX

**A clean, minimalist VoIP PBX built on Asterisk 22 LTS — without the FreePBX complexity.**

[![Asterisk 22 LTS](https://img.shields.io/badge/Asterisk-22.11%20LTS-F47B20?logo=asterisk&logoColor=white)](https://www.asterisk.org/)
[![Kotlin & Ktor](https://img.shields.io/badge/Kotlin-2.3%20%7C%20Ktor%203.6-7F52FF?logo=kotlin&logoColor=white)](https://ktor.io/)
[![Vue 3 & Tailwind v4](https://img.shields.io/badge/Vue-3.5%20%7C%20Tailwind%20v4-4FC08D?logo=vuedotjs&logoColor=white)](https://vuejs.org/)
[![Docker Compose](https://img.shields.io/badge/Docker-Compose-2496ED?logo=docker&logoColor=white)](https://docs.docker.com/compose/)
[![GHCR](https://img.shields.io/badge/Registry-GHCR-181717?logo=github&logoColor=white)](https://github.com/DQMME/simplepbx/pkgs/container/simplepbx)

[Quick Start](#quick-start) · [Documentation](#documentation) · [Deployment](docs/deployment.md) · [Configuration](docs/configuration.md)

</div>

---

## Highlights

- **PJSIP-only (`chan_pjsip`)** — Asterisk 22.11.0 LTS without legacy `chan_sip` overhead.
- **Full PBX feature set** — SIP trunks with DE/EU presets, `SIP`/`WEBRTC`/`BOTH` extensions, routing, ring groups, IVRs, time conditions & holidays, queues, conferences, voicemail, and FFmpeg-transcoded audio/MoH.
- **Built-in WebRTC softphone** — JsSIP browser phone proxied over `/ws/sip` on the same origin as the UI.
- **HD studio-grade audio** — Opus 48 kHz Fullband, adaptive jitter buffer, ConfBridge denoising, HD `wav16` voicemail, and SoXR + EBU R128 48 kHz / 16 kHz / 8 kHz audio transcoding.
- **Optional DNS-01 ACME TLS** — managed `simplepbx-acme` sidecar (`Netcup`, `Cloudflare`, `Hetzner Cloud DNS`, `IONOS`, or any of 214 `acme.sh` providers) controlled directly from the UI with live Asterisk cert reload.
- **Real-time console** — native Kotlin Coroutines AMI client streams live state and CDRs over WebSockets.
- **Clean Light & Dark UI** — minimalist Neutral-Zinc interface localized in **English** and **German**.
- **Hardened & E2E-tested** — verified against a real Asterisk 22 mock-provider sandbox (14/14 scenarios) before every GHCR publish.

## Quick Start

### 1. Start the stack

Pull the prebuilt GHCR images (`ghcr.io/dqmme/simplepbx` and `ghcr.io/dqmme/simplepbx-asterisk`) and start the stack:

```bash
curl -fsSLO https://raw.githubusercontent.com/DQMME/simplepbx/main/docker-compose.yml
curl -fsSLO https://raw.githubusercontent.com/DQMME/simplepbx/main/.env.example
cp .env.example .env
sed -i "s|^ASTERISK_AMI_SECRET=.*|ASTERISK_AMI_SECRET=$(openssl rand -hex 32)|" .env
docker compose up -d
```

> **Behind HTTPS / reverse proxy (Dokploy, Traefik, Caddy, nginx)?** Also set `SIMPLEPBX_COOKIE_SECURE=true`, `SIMPLEPBX_TRUST_FORWARDED_HEADERS=true`, and `SIMPLEPBX_PUBLIC_ORIGINS=https://pbx.example.com` in `.env` — see [Reverse Proxy Deployment](docs/deployment.md#reverse-proxy-dokploy-traefik-caddy-nginx).

### 2. Open required firewall / router ports

Docker publishes the SIP/RTP ports, but your **host firewall, cloud firewall (Hetzner, AWS, etc.), or home router** must allow them explicitly:

| Port | Protocol | Purpose |
|---|---|---|
| `5060` | `udp` + `tcp` | SIP signaling |
| `5061` | `tcp` | SIP-TLS signaling |
| `10000–10199` | `udp` | **RTP / SRTP audio** *(required — without this, calls ring with no audio)* |

Example with `ufw`:

```bash
sudo ufw allow 5060/udp
sudo ufw allow 5060/tcp
sudo ufw allow 5061/tcp
sudo ufw allow 10000:10199/udp
```

Never expose ports `5038` (AMI), `8088`, or `8089` (Asterisk HTTP/WS) publicly.

### 3. Run the Setup Wizard & set your External IP

Open **`http://127.0.0.1:8080`** (or your HTTPS domain) and complete the 3-step Setup Wizard.

In **Step 2** (or later under **Settings → Network & NAT**), enter your server's public IPv4 address under **External IP** (find it with `curl -4 ifconfig.me`) and apply the configuration. Without it, Asterisk advertises its internal Docker bridge IP (`172.x.x.x`) in SDP headers and calls have one-way or no audio.

### 4. Connect a phone & test audio

- **Built-in WebRTC Softphone / PWA** *(recommended)*: open SimplePBX over HTTPS and use the integrated browser phone — it reuses your reverse proxy's TLS certificate and works immediately.
- **External SIP app / desk phone** (Linphone, Zoiper, Yealink, etc.): start with **UDP or TCP port `5060`**. For **SIP-TLS on port `5061`** (plus SRTP on extensions), set `SIMPLEPBX_ACME_ENABLED=true` in `.env` (and restart the stack) and configure it under **Settings → TLS & Certificate** — see [SIP-TLS Certificate (Port 5061)](docs/deployment.md#sip-tls-certificate-port-5061).
- Dial **`*43`** (Echo Test) first to confirm two-way audio before testing external SIP trunks.

> **Prefer building from source?** Clone the repo and run `docker compose -f docker-compose.yml -f docker-compose.build.yml up -d --build` — see [Deployment](docs/deployment.md).

## Documentation

| Guide | Contents |
|---|---|
| [Deployment](docs/deployment.md) | GHCR images, reverse proxy & Dokploy/Traefik, host network mode, native Asterisk export |
| [Configuration](docs/configuration.md) | Environment variables, ports, NAT/external IP, provider presets, feature codes |
| [API & Tokens](docs/api.md) | Scoped Bearer tokens, expiration, OpenAPI 3.1 spec, and interactive docs |
| [Architecture](docs/architecture.md) | System diagram, tech stack, repository layout, config compiler, AMI & WebRTC proxy |
| [Development & Testing](docs/development.md) | Local backend/frontend builds, unit tests, and 14-scenario live SIP sandbox |
| [Security](docs/security.md) | Container hardening, Asterisk modules, auth/CSRF/CSP, media & backup protections |
