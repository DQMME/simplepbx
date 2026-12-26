# Deployment

SimplePBX runs cleanly via Docker Compose on a VPS, inside **Dokploy**, on a local LAN server, or by exporting its generated Asterisk config to a native Linux installation.

## Prebuilt GHCR Images (Default)

`docker-compose.yml` uses the prebuilt `linux/amd64` images from GitHub Container Registry by default (published only after backend tests, frontend checks, and the 14-scenario live SIP sandbox pass):

- `ghcr.io/dqmme/simplepbx:latest`
- `ghcr.io/dqmme/simplepbx-asterisk:latest`
- `ghcr.io/dqmme/simplepbx-acme:latest` *(optional automated DNS-01 SIP-TLS certificate manager, enabled via `SIMPLEPBX_ACME_ENABLED=true`)*

Pin a specific release tag via `SIMPLEPBX_VERSION` in `.env` (defaults to `latest`).

## Building from Source

If you prefer to build both images locally instead of pulling from GHCR, clone the repository and layer [`../docker-compose.build.yml`](../docker-compose.build.yml):

```bash
git clone https://github.com/DQMME/simplepbx.git
cd simplepbx
cp .env.example .env
sed -i "s|^ASTERISK_AMI_SECRET=.*|ASTERISK_AMI_SECRET=$(openssl rand -hex 32)|" .env
docker compose -f docker-compose.yml -f docker-compose.build.yml up -d --build
```

## Firewall & Required Ports

Allow these ports in your host firewall (`ufw`/`nftables`), your cloud provider firewall (Hetzner, AWS, etc.), or forward them on your home router:

| Port | Protocol | Purpose | Exposure |
|---|---|---|---|
| `5060` | `udp` + `tcp` | SIP signaling (`chan_pjsip`) | Public or LAN/VPN |
| `5061` | `tcp` | SIP-TLS signaling (`chan_pjsip`) | Public or LAN/VPN |
| `10000–10199` | `udp` | RTP / SRTP media audio | **Required** (otherwise calls ring with no audio) |
| `5038` | `tcp` | Asterisk AMI | **Internal only — never expose** |
| `8088` / `8089` | `tcp` | Asterisk HTTP/WS & HTTPS/WSS | **Internal only — never expose** |

Example with `ufw`:

```bash
sudo ufw allow 5060/udp
sudo ufw allow 5060/tcp
sudo ufw allow 5061/tcp
sudo ufw allow 10000:10199/udp
```

> **VPN note:** Avoid routing VoIP calls through **OpenVPN (especially TCP mode)** — TCP-over-TCP jitter causes choppy, noisy audio, and VPN subnets (`10.x`/`172.x`) match `local_net` by default and break NAT rewriting for RTP. Prefer direct TLS/SRTP or UDP WireGuard if you need a VPN.

## Reverse Proxy (Dokploy, Traefik, Caddy, nginx)

`simplepbx` binds to `127.0.0.1:8080` by default. Terminate TLS in front of port `8080` with WebSocket forwarding enabled for `/ws/events` and `/ws/sip`, and configure:

```env
SIMPLEPBX_COOKIE_SECURE=true
SIMPLEPBX_TRUST_FORWARDED_HEADERS=true
SIMPLEPBX_PUBLIC_ORIGINS=https://pbx.example.com
SIMPLEPBX_SETUP_TOKEN=<random-bootstrap-token>
```

> **Note:** Set `SIMPLEPBX_TRUST_FORWARDED_HEADERS=true` in `.env` (or your Dokploy environment settings) when running behind a reverse proxy so `X-Forwarded-Proto` and `X-Forwarded-For` are honored.

### Dokploy Compose Example

Attach **only** `simplepbx` to `dokploy-network` and remove its `ports:` mapping so Traefik routes HTTPS/WebSocket traffic to port `8080`. Keep `asterisk` on the stack's private `default` network with only SIP/RTP ports published:

```yaml
services:
  asterisk:
    image: ghcr.io/dqmme/simplepbx-asterisk:latest
    restart: unless-stopped
    security_opt:
      - no-new-privileges:true
    cap_drop:
      - ALL
    cap_add: [CHOWN, DAC_OVERRIDE, FOWNER, SETGID, SETUID]
    pids_limit: 512
    mem_limit: 1g
    environment:
      ASTERISK_AMI_USER: ${ASTERISK_AMI_USER:-simplepbx}
      ASTERISK_AMI_SECRET: ${ASTERISK_AMI_SECRET:?ASTERISK_AMI_SECRET must be set}
      ASTERISK_CERT_CN: ${ASTERISK_CERT_CN:-simplepbx.local}
      TZ: ${TZ:-Europe/Berlin}
    ports:
      - "5060:5060/udp"
      - "5060:5060/tcp"
      - "5061:5061/tcp"
      - "10000-10199:10000-10199/udp"
    volumes:
      - asterisk-simplepbx-conf:/etc/asterisk/simplepbx
      - asterisk-keys:/etc/asterisk/keys
      - asterisk-sounds-custom:/var/lib/asterisk/sounds/custom
      - asterisk-moh:/var/lib/asterisk/moh
      - asterisk-voicemail:/var/spool/asterisk/voicemail

  simplepbx:
    image: ghcr.io/dqmme/simplepbx:latest
    restart: unless-stopped
    depends_on:
      asterisk:
        condition: service_healthy
    security_opt:
      - no-new-privileges:true
    cap_drop:
      - ALL
    pids_limit: 256
    mem_limit: 1g
    networks:
      - default
      - dokploy-network
    environment:
      SIMPLEPBX_PORT: "8080"
      SIMPLEPBX_DATA_DIR: /data
      SIMPLEPBX_ASTERISK_CONF_DIR: /etc/asterisk/simplepbx
      SIMPLEPBX_ASTERISK_KEYS_DIR: /etc/asterisk/keys
      SIMPLEPBX_ACME_STATE_DIR: /var/lib/simplepbx-acme
      SIMPLEPBX_SOUNDS_DIR: /var/lib/asterisk/sounds/custom
      SIMPLEPBX_MOH_DIR: /var/lib/asterisk/moh
      SIMPLEPBX_VOICEMAIL_DIR: /var/spool/asterisk/voicemail
      SIMPLEPBX_COOKIE_SECURE: "true"
      SIMPLEPBX_TRUST_FORWARDED_HEADERS: "true"
      SIMPLEPBX_PUBLIC_ORIGINS: "https://pbx.example.com"
      SIMPLEPBX_SETUP_TOKEN: ${SIMPLEPBX_SETUP_TOKEN:-}
      ASTERISK_AMI_HOST: asterisk
      ASTERISK_AMI_PORT: "5038"
      ASTERISK_AMI_USER: ${ASTERISK_AMI_USER:-simplepbx}
      ASTERISK_AMI_SECRET: ${ASTERISK_AMI_SECRET:?ASTERISK_AMI_SECRET must be set}
      ASTERISK_HTTP_HOST: asterisk
      ASTERISK_HTTP_PORT: "8088"
      TZ: ${TZ:-Europe/Berlin}
    volumes:
      - simplepbx-data:/data
      - asterisk-simplepbx-conf:/etc/asterisk/simplepbx
      - asterisk-keys:/etc/asterisk/keys:ro
      - acme-state:/var/lib/simplepbx-acme
      - asterisk-sounds-custom:/var/lib/asterisk/sounds/custom
      - asterisk-moh:/var/lib/asterisk/moh
      - asterisk-voicemail:/var/spool/asterisk/voicemail

  # Optional: automated DNS-01 SIP-TLS certificate manager (controlled from Settings → TLS & Certificate)
  acme:
    image: ghcr.io/dqmme/simplepbx-acme:latest
    restart: unless-stopped
    security_opt:
      - no-new-privileges:true
    cap_drop:
      - ALL
    cap_add: [CHOWN, DAC_OVERRIDE, FOWNER, SETGID, SETUID]
    pids_limit: 128
    mem_limit: 256m
    environment:
      SIMPLEPBX_ACME_ENABLED: ${SIMPLEPBX_ACME_ENABLED:-false}
      TZ: ${TZ:-Europe/Berlin}
    volumes:
      - acme-state:/var/lib/simplepbx-acme
      - asterisk-keys:/etc/asterisk/keys

networks:
  dokploy-network:
    external: true

volumes:
  simplepbx-data:
  acme-state:
  asterisk-simplepbx-conf:
  asterisk-keys:
  asterisk-sounds-custom:
  asterisk-moh:
  asterisk-voicemail:
```

> **Prevent one-way or silent audio:**
> 1. Open `5060/udp`, `5060/tcp`, `5061/tcp`, and **`10000-10199/udp`** in your server/cloud firewall (see [Firewall & Required Ports](#firewall--required-ports)).
> 2. After completing the Setup Wizard, open **Settings → Network & NAT** and set your server's public IPv4 (`curl -4 ifconfig.me`) as **External IP**, then save/apply. Without it, Asterisk advertises the Docker bridge address (`172.x.x.x`) in SIP/SDP headers.

## SIP-TLS Certificate (Port 5061)

On first start, Asterisk auto-generates a **self-signed** TLS/DTLS certificate in the `asterisk-keys` volume (`/etc/asterisk/keys/asterisk.pem` and `asterisk.key`) using `ASTERISK_CERT_CN` as its Common Name.

- **Outbound SIP trunks** (e.g. sipgate TLS `5061`) verify the provider's certificate against `/etc/ssl/certs/ca-certificates.crt` — this works out of the box with no extra certificate setup.
- **Inbound SIP-TLS clients** (such as Linphone on port `5061`) validate the server certificate strictly and fail with `ioerror` against the self-signed certificate by default.

Choose one of these options for client connections:

1. **Built-in WebRTC Softphone / PWA (recommended):** uses HTTPS and `/ws/sip` behind your reverse proxy, so it automatically trusts your Let's Encrypt certificate.
2. **SIP over TCP or UDP (`5060`):** works immediately in Linphone, Zoiper, and desk phones without changing certificates (optionally tunnel over UDP WireGuard for encryption).
3. **Automated DNS-01 ACME container (recommended for SIP-TLS `5061`):** set `SIMPLEPBX_ACME_ENABLED=true` in `.env` (or your Dokploy environment) and restart the stack — zero port `80` / Traefik conflict! Open **Settings → TLS & Certificate**, pick your DNS provider (**Netcup**, **Cloudflare**, **Hetzner Cloud DNS**, **IONOS**, or **Third-party / Custom** for all 214 `acme.sh` DNS hooks), follow the built-in setup guide, run **Staging Test**, and issue your certificate. Asterisk watches `/etc/asterisk/keys/` automatically and reloads `res_pjsip.so` live on renewal without dropping calls.
4. **Manual CA-signed certificate for port `5061`:** copy `fullchain.pem` to `/etc/asterisk/keys/asterisk.pem` (`0640`, `asterisk:asterisk`) and `privkey.pem` to `/etc/asterisk/keys/asterisk.key` (`0600`, `asterisk:asterisk`) as **regular files** (`entrypoint.sh` refuses symlinks in `/etc/asterisk/keys/` for security), set `ASTERISK_CERT_CN` to match your domain, and reload (or let the watcher detect the update within 15 s):

   ```bash
   asterisk -rx "module reload res_pjsip.so"
   ```

## HD Audio Pipeline

- **Telephony:** Asterisk ships with fullband Opus (`max_bandwidth=full`, `max_playback_rate=48000`, `fec=yes`, `dtx=no`, `complexity=10`), adaptive `JITTERBUFFER` on trunk and extension call legs, ConfBridge `internal_sample_rate=auto` with denoising and jitter buffer, HD `wav16|wav` voicemail, WebRTC 48 kHz / 64 kbps Opus SDP tuning, and opt-in `SRTP (SDES)` on SIP extensions.
- **Announcements & MoH:** Uploaded files are transcoded via FFmpeg (`libsoxr` 28-bit resampler, triangular dither, high-pass filter, EBU R128 `-16 LUFS` loudness normalization) into **48 kHz `.sln48`**, **16 kHz `.sln16`**, and **8 kHz `.wav`**. Asterisk selects the highest matching resolution automatically, and the web UI streams the 48 kHz version on demand.

## Troubleshooting Audio & SIP Clients

| Symptom | Likely Cause | Fix |
|---|---|---|
| Linphone reports `ioerror` on TLS `5061` | Self-signed certificate on port `5061`, closed `5061/tcp` port, or legacy config still using `method=default` (TLS 1.0 in Asterisk 22) | Update to the latest `simplepbx-asterisk` image (`method=tlsv1_2`), open `5061/tcp`, and either install a CA-signed cert (above), switch Linphone to TCP/UDP `5060`, or use the WebRTC PWA softphone. |
| Calls ring and answer, but total silence in both directions | **External IP** is blank (SDP advertises `172.x.x.x`) and/or UDP `10000–10199` is blocked by the firewall | Set your server's public IPv4 in **Settings → Network & NAT**, apply config, and open `10000-10199/udp` (plus `5060/udp`) in host + cloud firewalls. |
| One-way, choppy, or noisy audio while connected via OpenVPN | OpenVPN subnet (`10.x`/`172.x`) matches `local_net` (breaking NAT rewriting) and TCP/mobile VPN jitter drops RTP packets | Disconnect OpenVPN and test directly with **External IP** set and UDP `10000–10199` open (or use UDP WireGuard). |
| Unsure whether the problem is the phone or the SIP trunk | Isolating internal vs trunk audio | Dial **`*43`** (Echo Test) from your phone first; only debug trunk/provider settings once `*43` echoes your voice cleanly. |

## Host Network Mode (LAN / Large RTP Ranges)

On local LAN servers (for example with a FRITZ!Box or hardware desk phones) or deployments needing large RTP port ranges without Docker NAT/conntrack overhead:

```bash
cp docker-compose.override.example.yml docker-compose.override.yml
docker compose up -d
```

In `network_mode: host`, `docker-compose.override.example.yml` pins `AMI_BIND_ADDR` to `127.0.0.1` and `ASTERISK_AMI_PERMIT` to `127.0.0.1/255.255.255.255`. Make sure TCP ports `8088` and `8089` are restricted by your host firewall (`ufw`/`nftables`/`iptables`) to loopback or your reverse proxy only.

## Export to Native Linux Asterisk

You can manage an existing Linux Asterisk 22 installation using SimplePBX's generated files:

1. Download the bundle from **Settings → Config Preview → Export** (`.tar.gz`).
2. Extract it to `/etc/asterisk/simplepbx/` (`chown asterisk:asterisk`, `chmod 660`).
3. Include each file from the matching Asterisk config (`pjsip.conf`, `extensions.conf`, `queues.conf`, `voicemail.conf`, `musiconhold.conf`, `confbridge.conf`, `rtp.conf`, `http.conf`, `res_parking.conf`):

   ```ini
   #include simplepbx/<name>_simplepbx.conf
   ```

   Reference base configs are available in [`../docker/asterisk/base-config/`](../docker/asterisk/base-config/).
4. Reload Asterisk:

   ```bash
   asterisk -rx "core reload"
   ```
