# Development & Testing

## Backend (Kotlin / Ktor / JDK 21)

```bash
cd backend
./gradlew test buildFatJar --no-daemon
```

Produces `backend/build/libs/simplepbx-all.jar`. If another JDK is installed locally, run Gradle inside `eclipse-temurin:21-jdk`:

```bash
docker run --rm \
  -v "$(pwd)/backend:/workspace" \
  -v simplepbx-gradle-cache:/root/.gradle \
  -w /workspace \
  eclipse-temurin:21-jdk \
  ./gradlew test buildFatJar --no-daemon --console=plain
```

Backend unit & integration tests cover:
- `AsteriskSanitizerTest` (INI/dialplan/CSV/IPv6/timezone validation)
- `AsteriskConfigCompilerTest` (all 9 generated `.conf` files, AOR naming, TLS verification, `BOTH` mode, `PICKUPMARK`, `SIMPLEPBX_EXT`, MoH, queues, ring groups)
- `AmiProtocolTest` (framing, headers, CDR parsing)
- `LiveStateServiceTest` (strict AMI event filtering, `AuthDetail` regression)
- `GermanHolidaysTest` (Easter algorithm & nationwide holidays)
- `ApiIntegrationTest` (auth, CSRF, rate limit, `token_version` revocation, masking, `/credentials`, parking reservations, tampered backup rejection)

## Frontend (Vue 3 / Vite / Node 24)

```bash
cd frontend
npm ci
npm run type-check
npm run test:unit
npm run build
```

For interactive local development with hot reload (proxies `/api` and `/ws` to `http://127.0.0.1:8080`):

```bash
npm run dev
```

Frontend unit tests cover the API client/CSRF/nested error envelope, destination formatting/validation, theme resolution, and 100% DE/EN i18n key parity.

## Live SIP Sandbox (14 E2E Scenarios)

The sandbox launches a mock SIP provider (Asterisk 22) alongside SimplePBX and Asterisk, then runs a SIPp + Python + FFmpeg test runner verifying:

1. Health, Setup Wizard, Auth, CSRF (`403`), JWT revocation (`401`), CSP & `theme-init.js`
2. Config apply & Asterisk diagnostics (`transport-tls` on `5061`)
3. SIP registration & live status (REST + `/ws/events`)
4. Internal call (`100 → 101`), active call state, and `ANSWERED` CDR
5. Echo test (`*43`)
6. Ring group (`600`, `RING_ALL` & `HUNT` failover)
7. FFmpeg audio upload & IVR (`500`) with real SIP INFO DTMF
8. Voicemail recording (`102`), WAV stream, move to `Old`, and delete
9. Time condition & manual override (`FORCE_OPEN` / `FORCE_CLOSED`)
10. Queue (`710`) with live `QueuePause(true/false)`
11. Conference (`800`) with 2 participants, live mute & kick
12. Mock SIP trunk registration, outbound call (`030999999`), and inbound DID (`49301234567 → 101`)
13. WebRTC endpoint (`100-webrtc`) & `/ws/sip` proxy Digest `REGISTER` (`200 OK`)
14. Auth rate limiting (`HTTP 429`)

Run locally:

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
