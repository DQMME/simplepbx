# Configuration

## Environment Variables

| Variable | Default | Description |
|---|---|---|
| `ASTERISK_AMI_SECRET` | *(required)* | Shared AMI secret (min. 16 chars, 32+ recommended; `change-me*` rejected). |
| `ASTERISK_AMI_USER` | `simplepbx` | AMI username written to `manager.conf`. |
| `ASTERISK_AMI_HOST` | `127.0.0.1` (`asterisk` in Compose) | Asterisk AMI host. |
| `ASTERISK_AMI_PORT` | `5038` | Asterisk AMI TCP port. |
| `ASTERISK_AMI_ENABLED` | `true` | Enable or disable AMI connection (used by tests). |
| `ASTERISK_HTTP_HOST` | `127.0.0.1` (`asterisk` in Compose) | Upstream Asterisk HTTP/WS host for `/ws/sip`. |
| `ASTERISK_HTTP_PORT` | `8088` | Upstream Asterisk HTTP/WS port. |
| `ASTERISK_CERT_CN` | `simplepbx.local` | Common Name for Asterisk's self-signed TLS/DTLS certificate. |
| `AMI_BIND_ADDR` | `0.0.0.0` (`127.0.0.1` in host override) | Interface AMI binds to inside the `asterisk` container. |
| `ASTERISK_AMI_PERMIT` | loopback + RFC1918 | Comma-separated IP/netmask list allowed to connect to AMI. |
| `SIMPLEPBX_PORT` | `8080` | Web UI, REST API, and WebSocket port. |
| `SIMPLEPBX_VERSION` | `latest` | Image tag pulled for `ghcr.io/dqmme/simplepbx` and `simplepbx-asterisk`. |
| `SIMPLEPBX_BIND_ADDR` | `127.0.0.1` | Host interface to publish `SIMPLEPBX_PORT` on (bridge mode). |
| `SIMPLEPBX_DATA_DIR` | `./data` (`/data` in Compose) | Directory holding `simplepbx.db` and `jwt.secret`. |
| `SIMPLEPBX_ASTERISK_CONF_DIR` | `/etc/asterisk/simplepbx` | Directory where generated `*_simplepbx.conf` files are written. |
| `SIMPLEPBX_SOUNDS_DIR` | `/var/lib/asterisk/sounds/custom` | Transcoded announcement audio storage. |
| `SIMPLEPBX_MOH_DIR` | `/var/lib/asterisk/moh` | Music-on-Hold classes storage. |
| `SIMPLEPBX_VOICEMAIL_DIR` | `/var/spool/asterisk/voicemail` | Asterisk voicemail spool directory. |
| `SIMPLEPBX_JWT_SECRET` | *(auto)* | Optional JWT HMAC secret (min. 32 chars). Auto-generated at `/data/jwt.secret` (`0600`) if empty. |
| `SIMPLEPBX_COOKIE_SECURE` | `false` | Set `true` when serving over HTTPS. |
| `SIMPLEPBX_TRUST_FORWARDED_HEADERS` | `false` | Set `true` behind a trusted reverse proxy (pass into Compose manually). |
| `SIMPLEPBX_PUBLIC_ORIGINS` | *(empty)* | Comma-separated allowed origins for CSRF & WebSocket checks. |
| `SIMPLEPBX_SETUP_TOKEN` | *(empty)* | Optional one-time token required by `POST /api/auth/setup`. |
| `SIMPLEPBX_RATE_LIMIT_MAX` | `10` | Max auth attempts per minute before returning HTTP `429`. |
| `TZ` | `Europe/Berlin` | Container timezone (used for time conditions and logs). |

## Ports

| Port | Protocol | Purpose | Exposed (Bridge Default) |
|---|---|---|---|
| `8080` | TCP | SimplePBX UI, REST API, `/ws/events`, `/ws/sip` | `127.0.0.1:8080` |
| `5060` | UDP / TCP | SIP signaling (`chan_pjsip`) | `0.0.0.0:5060` |
| `5061` | TCP | SIP-TLS signaling (`chan_pjsip`) | `0.0.0.0:5061` |
| `10000–10199` | UDP | RTP / SRTP media | `0.0.0.0:10000-10199` |
| `5038` | TCP | Asterisk AMI | **Internal only** |
| `8088` / `8089` | TCP | Asterisk HTTP/WS & HTTPS/WSS | **Internal only** |

## NAT & External IP

When running in Docker bridge mode or behind NAT, configure **Settings → Network/NAT** in the UI:

- **External IP** — your public IPv4 address (prevents one-way audio).
- **Local Networks** — private CIDRs that bypass NAT rewriting (default: `10.0.0.0/8,172.16.0.0/12,192.168.0.0/16`).
- **STUN Server** — optional STUN host:port for WebRTC ICE (default: `stun.l.google.com:19302`).

## SIP Provider Presets

Available directly when creating a trunk under **SIP Trunks**:

| Preset | Auth Mode | Default Host | Port / Transport |
|---|---|---|---|
| **Deutsche Telekom** | `REGISTRATION` | `sip-trunk.telekom.de` | `5060` / `udp` (TLS `5061` supported) |
| **sipgate** | `REGISTRATION` | `sipconnect.sipgate.de` | `5060` / `udp` |
| **easybell** | `REGISTRATION` | `sip.easybell.de` | `5060` / `udp` |
| **1&1** | `REGISTRATION` | `sip.1und1.de` | `5060` / `udp` |
| **AVM FRITZ!Box (LAN)** | `REGISTRATION` | `192.168.178.1` | `5060` / `udp` |
| **Generic SIP Registration** | `REGISTRATION` | *(manual)* | `5060` / `udp` |
| **IP Authentication / Peering** | `IP_AUTH` | *(manual + Match Hosts)* | `5060` / `udp` |

## Feature Codes & Reserved Numbers

| Code | Action |
|---|---|
| `*43` | Echo test |
| `*97` | Access own voicemail mailbox |
| `*98` | Voicemail login (enter mailbox & PIN) |
| `*8` | Group call pickup |
| `**<ext>` | Directed call pickup (via `PICKUPMARK`) |
| `*78` / `*79` | Enable / disable Do Not Disturb (DND) |
| `*72<number>` / `*73` | Enable / disable Call Forward Unconditional (digits/`+`) |
| `##` | Blind transfer (in-call DTMF) |
| `*2` | Attended transfer (in-call DTMF) |
| `*0` | Disconnect active call (in-call DTMF) |
| `700` / `701–709` | Call parking extension & slots *(reserved)* |
