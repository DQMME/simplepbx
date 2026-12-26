# Security

SimplePBX is hardened across containers, Asterisk, API authentication, media processing, and CI/CD.

## Container & Runtime Hardening

- **No default credentials** — Docker Compose fails fast without `ASTERISK_AMI_SECRET`. Both `AppConfig` and `docker/asterisk/entrypoint.sh` reject `change-me*` placeholders and short secrets (`< 16` chars for AMI, `< 32` chars for explicit JWT secrets).
- **Minimal privileges** — both containers run with `no-new-privileges:true`, `cap_drop: [ALL]`, memory limits (`1g`), and PID limits (`256`/`512`).
- **Isolated `simplepbx` app container** — runs non-root (UID `1000`, GID `101`), owns no access to `/etc/asterisk/keys`, and runs a read-only `root:asterisk 0440` fat JAR.
- **Symlink & atomic file safety** — `entrypoint.sh` generates TLS certificates (`asterisk.key` `0600`, `asterisk.pem` `0640`) and `manager.conf` (`0600`) inside root-only `mktemp -d` directories and aborts if symlinks exist in shared volumes. Generated Asterisk configs are written atomically with mode `0660`.

## Asterisk & Telephony Hardening

- **Restricted modules** — `app_system.so`, `app_tryexec.so`, `func_shell.so`, and `func_env.so` are disabled via `noload`; `live_dangerously = no`; legacy `chan_sip` and anonymous endpoint identification are disabled.
- **Minimal AMI scope** — AMI write privileges are limited to `system,call,agent,command,reporting`; port `5038` is never published in default bridge mode (and pinned to `127.0.0.1` in `docker-compose.override.example.yml`).
- **Verified outbound SIP-TLS** — `[transport-tls]` uses TLS 1.2 with `verify_server=yes` and `ca_list_file=/etc/ssl/certs/ca-certificates.crt`.
- **Dialplan hardening** — inbound/IVR/ring-group/queue legs receive `XFER_FLAGS=t` and `TRANSFER_CONTEXT=from-internal-extensions` (blocking caller-initiated outbound transfer abuse); outbound `${EXTEN}` and inbound `cidFilter` are filtered via `FILTER(0-9+*#,...)`; `FWD_DEPTH` guards against forwarding loops; dynamic forwarding `*72` restricts targets to digits/`+`.

## Web, API, Media & Backup Protection

- **Authentication & session revocation** — BCrypt (cost 12, 72 UTF-8 byte cap, dummy check on missing user) and HS256 JWT stored in an `HttpOnly; SameSite=Lax` cookie (`Secure` when `SIMPLEPBX_COOKIE_SECURE=true`). A per-user `token_version` claim revokes tokens immediately on logout and password change.
- **CSRF & CSWSH** — mutating `/api/**` calls require `X-SimplePBX-CSRF: 1` plus same-origin validation; `/ws/events` and `/ws/sip` validate `Origin` and enforce connection caps (`32` / `16`).
- **Rate limiting** — applied to `/api/auth/login` (IP + IP/username), `/api/auth/setup`, `/api/auth/password`, `/api/audio`, and `/api/system/restore`.
- **Strict CSP & headers** — `Content-Security-Policy` uses `script-src 'self'` (zero inline scripts via `public/theme-init.js`), alongside `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: same-origin`, `Permissions-Policy`, and conditional HSTS.
- **Credential masking** — trunk and extension passwords and voicemail PINs are masked in list/get endpoints and redacted in `GET /api/config/preview`. Explicit retrieval is confined to `/api/extensions/{id}/credentials` and `/api/extensions/{id}/webrtc-config`.
- **FFmpeg, voicemail & backup safety** — FFmpeg/FFprobe run without a shell using `-nostdin`, `-protocol_whitelist file`, format allowlist, duration (`600s`) and size (`25 MB`) caps, and no raw `.wav` fallback. Voicemail and backup operations enforce `NOFOLLOW_LINKS`, canonical path containment, private `0700` staging dirs, `PRAGMA trusted_schema = OFF;`, tar entry limits (`5,000`), and full `AsteriskSanitizer` re-validation before swapping a restored database.
- **CSV export** — neutralizes leading formula characters (`=`, `+`, `-`, `@`, `\t`, `\r`, `\n`, `|`), including after leading whitespace.

## CI/CD Release Gate

`.github/workflows/publish-ghcr.yml` runs with least-privilege permissions (`contents: read`; `packages: write` only in the `publish` job) and publishes images to GHCR **only** after `.github/workflows/ci.yml` passes backend tests, frontend checks, and all 14 live SIP sandbox E2E scenarios.
