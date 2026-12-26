# SimplePBX

Moderne, selbst gehostete VoIP-Telefonanlage auf Basis von **Asterisk 22 LTS**, **Kotlin/Ktor** und **Vue 3 / Tailwind v4** – inklusive integriertem **WebRTC-Softphone** und gehärtetem Docker-Setup.

## Architektur

```text
Browser / Deskphone / SIP-Provider
   │  HTTP/WS (127.0.0.1:8080 via TLS-Proxy)        SIP/TLS/SRTP/RTP (5060, 5061, 10000-10199)
   ▼                                                ▼
┌────────────────────────────┐   shared volumes  ┌──────────────────────────────┐
│  simplepbx (non-root)      │◄─────────────────►│  asterisk (Asterisk 22 LTS)  │
│  Kotlin/Ktor + Vue 3 SPA   │   AMI (5038)      │  PJSIP, SRTP, Opus, WebRTC   │
│  SQLite, FFmpeg, WS-Proxy  │   HTTP/WS (8088)  │  UID 100 / GID 101           │
└────────────────────────────┘                   └──────────────────────────────┘
```

- **`simplepbx`**: Liefert die Vue-3-Weboberfläche, REST-API, Live-Events (`/ws/events`), den authentifizierten SIP-WebSocket-Proxy (`/ws/sip`) und kompiliert alle Änderungen atomar nach `/etc/asterisk/simplepbx/*.conf`.
- **`asterisk`**: Alpine-3.25-Image mit **Asterisk 22.11.0 LTS**, `res_pjsip`, `res_srtp`, `codec_opus_open_source`, `res_pjsip_transport_websocket`, `app_queue`, `app_confbridge`, `app_voicemail` und `cdr_manager`.

## Features

- **SIP-Anbieter & Trunks** inkl. Presets (u. a. DE-Provider), Registration- und IP-Auth
- **Nebenstellen** (`SIP`, `WEBRTC` oder `BOTH`) mit Codecs, DND, Weiterleitungen, Ruf-/Pickup-Gruppen & Voicemail
- **Inbound- & Outbound-Routing** mit DID/CID-Filtern, Präfixen und Trunk-Failover
- **Anrufgruppen** (`RING_ALL`, `HUNT`, `MEMORY_HUNT`, `RANDOM`)
- **IVR-Menüs** mit eigenem Audio-Upload (FFmpeg-Transkodierung zu WAV/SLN16) und DTMF-Routing
- **Zeitbedingungen & Feiertage** (inkl. deutschem Feiertags-Preset und manueller Überschreibung)
- **Warteschlangen** inkl. Agenten-Pause/Fortsetzen und Live-Status
- **Konferenzen** (`ConfBridge`) mit Live-Mute und Kick
- **Voicemail** (Aufnahme, Abhören im Browser, Verschieben zwischen `INBOX`/`Old`, Löschen)
- **Audio & Music-on-Hold (MoH)** mit Verwaltung eigener Klassen
- **Live-Dashboard & CDR** via WebSocket in Echtzeit, CSV-Export und Backup/Restore (`.tar.gz`)
- **Integriertes WebRTC-Softphone** (JsSIP über `/ws/sip`)
- **Dark/Light Mode** sowie **Deutsch/Englisch** (`DE`/`EN`)

## Schnellstart (Docker Compose)

1. Umgebungskonfiguration anlegen und ein starkes AMI-Secret generieren:

   ```bash
   cp .env.example .env
   sed -i "s|^ASTERISK_AMI_SECRET=.*|ASTERISK_AMI_SECRET=$(openssl rand -hex 32)|" .env
   ```

   Optional kann `SIMPLEPBX_SETUP_TOKEN` gesetzt werden, um den initialen Setup-Wizard abzusichern. `SIMPLEPBX_JWT_SECRET` bleibt standardmäßig leer – das Backend erzeugt dann automatisch ein CSPRNG-Secret und speichert es in `/data/jwt.secret` (`0600`).

2. Stack bauen und starten:

   ```bash
   docker compose up -d --build
   ```

3. Weboberfläche öffnen: `http://127.0.0.1:8080` und den Setup-Wizard abschließen.

> **Wichtig (Produktion & TLS):** `simplepbx` bindet standardmäßig nur an `127.0.0.1:8080` (`SIMPLEPBX_BIND_ADDR`). Für produktiven Zugriff einen Reverse-Proxy mit TLS (z. B. Caddy, nginx oder Traefik) vorschalten, `SIMPLEPBX_COOKIE_SECURE=true` sowie `SIMPLEPBX_PUBLIC_ORIGINS=https://pbx.example.com` und optional `SIMPLEPBX_TRUSTED_PROXIES` setzen.

## Fertige GHCR-Images nutzen

Die CI-Pipeline veröffentlicht beide Images nach erfolgreichem Backend-, Frontend- und Live-SIP-E2E-Gate in der GitHub Container Registry (`linux/amd64`):

- `ghcr.io/<owner>/simplepbx:latest`
- `ghcr.io/<owner>/simplepbx-asterisk:latest`

Zum Einbinden einfach in `docker-compose.yml` (oder einer Override-Datei) `image: ghcr.io/<owner>/simplepbx:latest` bzw. `image: ghcr.io/<owner>/simplepbx-asterisk:latest` statt `build:` verwenden (für Multi-Arch `linux/arm64` siehe Kommentar in `.github/workflows/publish-ghcr.yml`).

## Host-Netzwerk-Modus & Ports

Auf Linux-Produktionshosts ohne Docker-NAT für SIP/RTP:

```bash
cp docker-compose.override.example.yml docker-compose.override.yml
```

| Port | Protokoll | Zweck | Host-Veröffentlichung (Bridge-Default) |
|---|---|---|---|
| `8080` | TCP | SimplePBX Web-UI, API & `/ws/*` | `127.0.0.1:8080` |
| `5060` | UDP/TCP | SIP (PJSIP) | `0.0.0.0:5060` |
| `5061` | TCP | SIP-TLS (PJSIP) | `0.0.0.0:5061` |
| `10000-10199` | UDP | RTP/SRTP Medien | `0.0.0.0:10000-10199` |
| `5038` | TCP | Asterisk AMI | **nein** (intern; Host-Mode: `127.0.0.1`) |
| `8088` / `8089` | TCP | Asterisk HTTP/WS & HTTPS/WSS | **nein** (intern; Host-Mode per Firewall schützen!) |

## Live-SIP-Sandbox E2E-Tests

Die Sandbox startet einen eigenen Mock-SIP-Provider (Asterisk 22) sowie einen Test-Runner (SIPp + Python + FFmpeg + WebSockets) und prüft 14 End-to-End-Szenarien (Auth/CSRF/JWT-Revocation, Config-Apply, SIP-Registrierung, interne Calls & CDR, `*43`, Ring Groups, Audio-Upload & IVR-DTMF, Voicemail, Zeitbedingungen, Queues, Konferenz Mute/Kick, Trunk-Registrierung/Outbound/Inbound, WebRTC `/ws/sip` und Rate-Limit):

```bash
ASTERISK_AMI_SECRET="$(openssl rand -hex 32)" \
MOCK_TRUNK_SECRET="$(openssl rand -hex 32)" \
MOCK_AMI_SECRET="$(openssl rand -hex 32)" \
docker compose -p simplepbx-sandbox -f docker-compose.yml -f docker-compose.sandbox.yml --profile runner up -d --build --wait asterisk mock-sip-provider simplepbx

ASTERISK_AMI_SECRET="<wie oben>" \
MOCK_TRUNK_SECRET="<wie oben>" \
MOCK_AMI_SECRET="<wie oben>" \
docker compose -p simplepbx-sandbox -f docker-compose.yml -f docker-compose.sandbox.yml --profile runner run --rm --build sip-sandbox-runner

docker compose -p simplepbx-sandbox -f docker-compose.yml -f docker-compose.sandbox.yml --profile runner down -v
```

*(Für reproduzierbare lokale Runs können die drei temporären Secrets in derselben Shell in Variablen exportiert werden – niemals in `.env` committen.)*

## Export für natives Linux-Asterisk

Über **Konfiguration → Export** lädt SimplePBX ein `.tar.gz`-Archiv mit allen generierten `*_simplepbx.conf`-Dateien herunter. Auf einem bestehenden Linux-Asterisk-22-System:

1. Archiv nach `/etc/asterisk/simplepbx/` entpacken (`chown asterisk:asterisk`, `chmod 660`).
2. In den Hauptdateien (`pjsip.conf`, `extensions.conf`, `queues.conf`, `voicemail.conf`, `musiconhold.conf`, `confbridge.conf`, `rtp.conf`, `http.conf`, `res_parking.conf`) jeweils `#include simplepbx/<datei>_simplepbx.conf` einbinden (Vorlagen unter `docker/asterisk/base-config/`).
3. `asterisk -rx "core reload"` ausführen.

## Sicherheits-Highlights

- **Keine Default-Secrets**: Compose bricht ohne `ASTERISK_AMI_SECRET` ab; `entrypoint.sh` lehnt `change-me*`, `< 16` Zeichen und Steuer-/Sonderzeichen ab.
- **Gehärtete Container**: `no-new-privileges:true`, `cap_drop: [ALL]` (`simplepbx` ohne Zusatz-Capabilities, JAR `root:asterisk 0440`, kein Mount auf `/etc/asterisk/keys`), Asterisk läuft nach Initialisierung als `asterisk:asterisk` (UID `100` / GID `101`).
- **Deaktivierte gefährliche Module**: `app_system.so`, `app_tryexec.so`, `func_shell.so`, `func_env.so` per `noload` gesperrt; `live_dangerously = no`; minimale AMI-Schreibrechte (`system,call,agent,command,reporting`).
- **Symlink- & Atomaritäts-Schutz**: TLS-Keys und `manager.conf` werden in Root-only `mktemp -d`-Ordnern erzeugt und atomar verschoben; Symlinks in Shared-Verzeichnissen führen zum sofortigen Abbruch.
- **Web- & API-Sicherheit**: striktes `AsteriskSanitizer`-Escaping, `X-SimplePBX-CSRF: 1` + Origin-Prüfung, serverseitige JWT-Revocation via `token_version`, Auth-Rate-Limiting (`HTTP 429`), strikte Content-Security-Policy (ohne Inline-Skripte dank `theme-init.js`), maskierte Credentials in API-Listen.
- **CI-Gate vor Release**: GHCR-Images werden erst nach bestandenen Backend-, Frontend- und Live-SIP-E2E-Tests mit minimalen GitHub-Token-Berechtigungen veröffentlicht.
