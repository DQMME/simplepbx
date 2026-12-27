# REST API & Tokens

SimplePBX exposes a scoped REST API backed by a live **OpenAPI 3.1.0** specification (`/api/openapi.json`) and a built-in interactive documentation UI inside the dashboard (`/api-docs`).

## Creating an API Token

1. Sign in to the SimplePBX dashboard and open **API Tokens** (`/api-tokens`), or navigate via **Settings → Security**.
2. Click **New token**, choose a descriptive name, set an **expiration date** (`7d`, `30d`, `90d`, `1y`, custom date/time, or never), and select only the **scopes** your integration requires.
3. Copy the generated secret (`spbx_...`) immediately. It is displayed only once and stored server-side solely as a SHA-256 hash.

## Authentication

Pass your token using the standard HTTP Bearer scheme:

```bash
curl -H "Authorization: Bearer spbx_..." https://pbx.example.com/api/whoami
```

Security properties:

- **No CSRF header required** for Bearer-authenticated mutating requests (`POST`, `PUT`, `PATCH`, `DELETE`). Cookie-based browser requests still enforce `X-SimplePBX-CSRF: 1` and Origin checks.
- **No cookie fallback**: if an `Authorization` header is present with an invalid or expired token, the request fails with `401 Unauthorized` even if a valid session cookie is attached.
- **Session-only routes**: token management (`/api/tokens*`), password/profile changes, 2FA/passkeys, logout, and WebSockets (`/ws/events`, `/ws/sip`) reject API tokens with `403 SESSION_REQUIRED`.
- **Rate limiting**: repeated failed Bearer authentication attempts per IP return `429 RATE_LIMITED`.

## Scopes

Every API endpoint requires a specific scope (shown on each endpoint in `/api-docs` and via `x-required-scope` in `/api/openapi.json`):

| Group | Scopes | Notes |
|---|---|---|
| Dashboard & Live | `dashboard:read`, `live:control` | Hang up channels, pause queue agents, mute/kick conference members |
| Extensions | `extensions:read`, `extensions:credentials`, `extensions:write` | `extensions:credentials` is **sensitive** (returns SIP passwords & WebRTC config) |
| SIP Trunks | `trunks:read`, `trunks:write` | Includes trunk connection diagnostics (`POST /api/trunks/test`) |
| Routing & Services | `routing:read`, `routing:write` | Inbound/outbound routes, call flows, ring groups, IVRs, time rules, holidays, queues, conferences |
| Call Logs | `cdrs:read` | Paginated CDR queries and CSV export |
| Voicemail | `voicemail:read`, `voicemail:write` | List, stream WAV, move folders, delete |
| Audio & MoH | `audio:read`, `audio:write` | Upload/delete/stream announcements and MoH classes |
| Config | `config:read`, `config:apply` | Preview/export config and apply/reload Asterisk |
| System | `system:read`, `system:write` | `system:write` is **sensitive** (settings, ACME, backup & restore) |

## Interactive Docs & OpenAPI Spec

- **Dashboard UI**: `/api-docs` — clean two-column reference with instant search (`/`), scope compatibility checks, `cURL` / `JavaScript` / `Python` code snippets, and a live request playground. Tokens entered there stay strictly in memory.
- **Machine-readable spec**: `GET /api/openapi.json` (requires a valid session or any valid Bearer token).

## Quick Examples

```bash
# List extensions
curl -H "Authorization: Bearer spbx_..." https://pbx.example.com/api/extensions

# Create an extension (no CSRF header needed)
curl -X POST https://pbx.example.com/api/extensions \
  -H "Authorization: Bearer spbx_..." \
  -H "Content-Type: application/json" \
  -d '{"number":"105","name":"Office Desk","endpointType":"BOTH"}'

# Download OpenAPI 3.1.0 schema
curl -H "Authorization: Bearer spbx_..." https://pbx.example.com/api/openapi.json -o simplepbx-openapi.json
```
