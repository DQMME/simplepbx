# Architecture

SimplePBX separates PBX configuration and real-time management from Asterisk itself: SQLite is the single source of truth, a deterministic compiler generates clean PJSIP/dialplan files, and a native Kotlin Coroutines AMI client streams live state to the browser.

## System Overview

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

- **`simplepbx`** serves the Vue 3 SPA, REST API, live event WebSocket (`/ws/events`), authenticated SIP WebSocket proxy (`/ws/sip`), FFmpeg audio conversion, voicemail management, and hot SQLite backups.
- **`asterisk`** runs Asterisk 22.11.0 LTS on Alpine 3.25 with `chan_pjsip`, `res_srtp`, `codec_opus_open_source`, `res_pjsip_transport_websocket`, `app_queue`, `app_confbridge`, `app_voicemail`, `cdr_manager`, and `res_parking`.

## Tech Stack

| Layer | Technologies |
|---|---|
| **Backend** (`backend/`) | Kotlin 2.3.21, Ktor 3.6.3 (Netty), Exposed 1.6.2 (`org.jetbrains.exposed.v1.*`), SQLite WAL (HikariCP pool size 1), Gradle 8.14.2, JDK 21 |
| **Frontend** (`frontend/`) | Vue 3.5, TypeScript, Vite, Tailwind CSS v4, Pinia, Vue Router, `vue-i18n` (`DE`/`EN`), JsSIP, Vitest |
| **PBX** (`docker/asterisk/`) | Alpine 3.25, Asterisk 22.11.0 LTS, `chan_pjsip`, `res_srtp`, `codec_opus_open_source` |
| **Sandbox** (`sandbox/`) | Mock SIP provider (Asterisk 22), SIPp v3.7.7, Python (`httpx`, `websockets`), FFmpeg |
| **CI / CD** (`.github/workflows/`) | GitHub Actions CI + reusable test gate before GHCR publish |

## Key Design Decisions

### Deterministic Asterisk Config Compiler
`AsteriskConfigCompiler` renders 9 focused configuration files under `/etc/asterisk/simplepbx/`:

- `pjsip_simplepbx.conf` (UDP/TCP/TLS/WS/WSS transports, trunks with `line=yes` + `endpoint=`, extensions in `SIP`, `WEBRTC`, or `BOTH` mode)
- `extensions_simplepbx.conf` (BLF hints, feature codes, internal dialing with `PICKUPMARK` & `SIMPLEPBX_EXT`, inbound/outbound routes, ring groups, IVRs, time conditions, queues, conferences)
- `queues_simplepbx.conf`, `voicemail_simplepbx.conf`, `musiconhold_simplepbx.conf`, `confbridge_simplepbx.conf`, `rtp_simplepbx.conf`, `http_simplepbx.conf`, `res_parking_simplepbx.conf`

`ConfigApplyService` validates the entire snapshot via `AsteriskSanitizer`, writes each file atomically (`*.tmp` → move with `0660`), and reloads only the affected modules via AMI.

### Native Coroutines AMI Client & Live Events
`AmiClient` connects over TCP to Asterisk's AMI (`:5038`) with exponential backoff reconnect, `ActionID` correlation, and strict event-type filtering. `LiveStateService` keeps an immutable live snapshot of endpoints, trunk registrations, active calls, queues, and conferences, persists `Cdr` events to SQLite, and pushes updates over `/ws/events`.

### Dual-Mode (`BOTH`) Extensions & `/ws/sip` Proxy
Because Asterisk PJSIP cannot mix classical SIP and WebRTC DTLS/AVPF settings on the same endpoint, `BOTH` mode generates `[<num>]` and `[<num>-webrtc]` sharing BLF hints and voicemail, ringing both in parallel. Ktor proxies browser WebSockets from `/ws/sip` to `ws://asterisk:8088/ws` with `Sec-WebSocket-Protocol: sip`, so the built-in JsSIP softphone works on the same origin without extra ports or self-signed browser warnings.

## Repository Layout

```text
simplepbx/
├── backend/                   # Kotlin / Ktor API, AMI client, config compiler, tests
├── frontend/                  # Vue 3 + Tailwind v4 UI, i18n (DE/EN), JsSIP softphone
├── docker/asterisk/           # Asterisk 22 LTS image, entrypoint, base configs
├── docs/                      # Detailed project documentation
├── sandbox/                   # Mock SIP provider & SIPp/Python E2E runner
├── .github/workflows/         # CI test gate & GHCR image publishing
├── Dockerfile                 # Multi-stage SimplePBX image
├── docker-compose.yml         # Default Compose stack
├── docker-compose.sandbox.yml # Sandbox E2E Compose overlay
└── docker-compose.override.example.yml
```
