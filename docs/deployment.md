# Deployment

SimplePBX runs cleanly via Docker Compose on a VPS, inside **Dokploy**, on a local LAN server, or by exporting its generated Asterisk config to a native Linux installation.

## Prebuilt GHCR Images (Default)

`docker-compose.yml` uses the prebuilt `linux/amd64` images from GitHub Container Registry by default (published only after backend tests, frontend checks, and the 14-scenario live SIP sandbox pass):

- `ghcr.io/dqmme/simplepbx:latest`
- `ghcr.io/dqmme/simplepbx-asterisk:latest`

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

## Reverse Proxy (Dokploy, Traefik, Caddy, nginx)

`simplepbx` binds to `127.0.0.1:8080` by default. Terminate TLS in front of port `8080` with WebSocket forwarding enabled for `/ws/events` and `/ws/sip`, and configure:

```env
SIMPLEPBX_COOKIE_SECURE=true
SIMPLEPBX_TRUST_FORWARDED_HEADERS=true
SIMPLEPBX_PUBLIC_ORIGINS=https://pbx.example.com
SIMPLEPBX_SETUP_TOKEN=<random-bootstrap-token>
```

> **Note:** `SIMPLEPBX_TRUST_FORWARDED_HEADERS` is not mapped in the default `docker-compose.yml` — add it explicitly to the `simplepbx` service `environment:` block when running behind a reverse proxy.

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
      - asterisk-sounds-custom:/var/lib/asterisk/sounds/custom
      - asterisk-moh:/var/lib/asterisk/moh
      - asterisk-voicemail:/var/spool/asterisk/voicemail

networks:
  dokploy-network:
    external: true

volumes:
  simplepbx-data:
  asterisk-simplepbx-conf:
  asterisk-keys:
  asterisk-sounds-custom:
  asterisk-moh:
  asterisk-voicemail:
```

> **Prevent one-way audio:** After completing the Setup Wizard, open **Settings → Network/NAT** and set your server's public IPv4 as **External IP**, then apply the configuration. Without it, Asterisk advertises the Docker bridge address (`172.x.x.x`) in SIP/SDP headers.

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
