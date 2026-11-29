# AURA Deployment Guide

Two services: **Server 1** (public API + control plane) and **Server 2**
(AURA Brain: Gateway-backed inference, Personal Brain, and object storage).
Clients only ever talk to Server 1; it calls Server 2 with the shared internal
token.

```
App ──HTTPS+JWT──► Server 1 ──Bearer INTERNAL_API_TOKEN──► Server 2 /v1/brain/infer
                             └──Bearer STORAGE_API_TOKEN──► Server 2 /v1/objects
```

Server 2 does not load local model weights, does not require a GPU, and does not
bundle a checkpoint. Inference uses provider credentials configured by an
administrator through `/v1/admin/ai`.

## Topology options

| Option | Server 1 | Server 2 |
|--------|----------|----------|
| A. Cloud + laptop | Render | Laptop model-free Server 2 + Cloudflare Tunnel |
| B. All-cloud | Render | Render + provider Gateway + disk or R2 |
| C. Single VM | Same VM via Docker | Same VM via Docker |

For the current Render + laptop setup, follow
[AURA Render setup](docs/AURA_RENDER_SETUP.md). The root `render.yaml` defines
Server 1 only; Server 2 is not a Render Blueprint service.

---

## Option A - Server 2 on the laptop behind Cloudflare Tunnel

### 1. Run model-free Server 2

```bash
cd server2
python -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt
```

Create `server2/.env`:

```env
INTERNAL_API_TOKEN=<same strong token as Server 1>
STORAGE_API_TOKEN=<same as Server 1 STORAGE_API_TOKEN>
BRAIN_RUNTIME_MODE=external
PROVIDER_ENCRYPTION_KEY=<Fernet key>
BRAIN_ADMIN_OWNER_IDS=<Server 1 owner UUID allowed to administer the Gateway>
STORAGE_BACKEND=local
STORAGE_DATA_DIR=./data
STORAGE_DATABASE_URL=sqlite+aiosqlite:///./data/storage.db
```

Generate a Fernet key with:

```bash
python -c "from cryptography.fernet import Fernet; print(Fernet.generate_key().decode())"
```

`INTERNAL_API_TOKEN` is the application-layer shared secret. Generate it once
with a secure secret manager, then configure the exact same value separately in
Server 2's local `.env` and Server 1's Render environment. Process environment
variables override `.env`; the two files do not synchronize automatically.
Never put secrets in the repository, client apps, command-line arguments, or logs.

`STORAGE_API_TOKEN` can be a separate shared secret if configured identically on
both services. If omitted on Server 2, it falls back to `INTERNAL_API_TOKEN`.
Rotating either token is an operational change: update both services together
and restart/redeploy.

Start Server 2:

```bash
python -m uvicorn app.main:app --host 127.0.0.1 --port 8001
```

Check `GET http://127.0.0.1:8001/health`; it reports API liveness with
`model_loaded: false`, which is expected. Storage health is at
`/v1/storage/health`.

### 2. Configure the Gateway

Call `/v1/admin/ai` with the internal bearer token and an admin owner UUID from
`BRAIN_ADMIN_OWNER_IDS`. Add one encrypted credential per provider, then map each
`source_app` to a provider/model. See `server2/README.md` for exact request
bodies and supported providers.

Do not put provider API keys in `server2/.env` or in Server 1. Keys are
encrypted at rest and are never returned by an API.

### 3. Expose it to Server 1 without port forwarding

Server 1 runs on Render, so it can only originate outbound connections. The
tunnel must be outbound-only from the laptop (no inbound port opened) and
reachable from Render as an HTTPS endpoint.

**Recommended: Cloudflare Tunnel + Cloudflare Access (service token).**

1. Create a named tunnel for a hostname (for example `brain.example.com`) pointing at
   `http://127.0.0.1:8001`, and run `cloudflared` on the laptop. A throwaway
   tunnel works but changes URL on restart:
   ```bash
   cloudflared tunnel --url http://127.0.0.1:8001
   ```
2. In Cloudflare Zero Trust, create a service token and an Access
   application/policy for that hostname.
3. On Server 1 set `AI_ACCESS_CLIENT_ID` / `AI_ACCESS_CLIENT_SECRET`; Server 1
   sends them as `CF-Access-Client-Id` / `CF-Access-Client-Secret`.
   `INTERNAL_API_TOKEN` remains the second, application-layer check.

> **Tailscale caveat:** Render web services lack `NET_ADMIN`/TUN, so a Render
> service cannot join a tailnet like a normal node. Tailscale requires userspace
> networking or a subnet-router service. Cloudflare Tunnel avoids that.

Do not expose port 8001 directly to the public internet and do not disable TLS
verification or token checks.

### 4. Point Server 1 at the tunnel

In Server 1's environment (Render dashboard secrets - never in the repo):

```env
AI_SERVER_URL=https://brain.example.com
STORAGE_SERVER_URL=https://brain.example.com
INTERNAL_API_TOKEN=<same strong token as Server 2>
STORAGE_API_TOKEN=<same storage token as Server 2>
AI_SERVER_MODEL=provider-managed
AI_ACCESS_CLIENT_ID=<cloudflare access client id>
AI_ACCESS_CLIENT_SECRET=<cloudflare access client secret>
```

`source_app` is sent by Server 1 in the inference request. Server 2 uses it to
select the administrator-configured provider/model.

### 5. Keep the laptop alive

- Power settings: lid close = do nothing, disable sleep/hibernate, stay plugged in.
- Autostart Server 2 + the tunnel on boot (`systemd`, Task Scheduler, or Docker).

### 6. Failover when the laptop is off

Storage and Brain data on the laptop are unavailable while it is off. To keep
brain queries working, configure Server 1's separately managed fallback provider:

```env
AI_FALLBACK_ENABLED=true
AI_FALLBACK_URL=https://api.groq.com/openai/v1
AI_FALLBACK_KEY=<provider api key>
AI_FALLBACK_MODEL=<provider model id>
```

When Server 2 is unreachable, Server 1 answers via this provider with source
`external_fallback`. Sensitive context keys (vault/password/secret/token/jwt)
are stripped before sending. This fallback is independent of Server 2's Gateway.

---

## Option B - all-cloud deployment

`render.yaml` defines only the Server 1 service (`aura-server1a-core`). Deploy
Server 2 separately on a VM/container host or add your own Render service
definition if desired.

- Postgres: Neon → `POSTGRES_URL`
- Redis: Upstash → `REDIS_URL` (`rediss://...`)
- Qdrant: Qdrant Cloud → `QDRANT_URL` and `QDRANT_API_KEY`
- Object storage: persistent disk at `/var/data` or Cloudflare R2 via
  `STORAGE_BACKEND=s3` plus `S3_ENDPOINT_URL`, `S3_BUCKET`, `S3_ACCESS_KEY`,
  `S3_SECRET_KEY`.

Server 2 runs with `BRAIN_RUNTIME_MODE=external` and a `PROVIDER_ENCRYPTION_KEY`.
Configure provider credentials after boot through `/v1/admin/ai`; no provider
key belongs in environment variables.

Set Server 1's `AI_SERVER_URL` and `STORAGE_SERVER_URL` to Server 2's reachable
URL, and `AI_SERVER_MODEL=provider-managed` unless you deliberately override
the display model id. Server 1's start command runs `alembic upgrade head`.

---

## Option C - single VM

```bash
cd server1 && docker compose up -d --build
```

Expose only Server 1's port (8000) publicly, behind a TLS-terminating proxy.
Server 2's compose configuration requires `PROVIDER_ENCRYPTION_KEY` at startup.

---

## Schema provisioning and first-user check

Registration and login require Server 1's database schema. The container
command runs `alembic upgrade head` before `uvicorn`; the Alembic URL is
normalised to installed psycopg v3, so a bare `postgresql://` URL works.

- `GET /api/v1/health` only reports `database: connected` when core tables
  (`users`, `ai_identities`, `personal_ai_brains`, `sessions`,
  `brain_memories`) are present.
- If a deploy ever regresses to "health green but registration 500", run
  `alembic upgrade head` against `POSTGRES_URL` (or `alembic current`) before
  changing application code.
- Server 2's additive migration version is `SCHEMA_VERSION = 3`; no user records
  are dropped by migration.

## Verification checklist

1. `GET /health` on Server 2 returns API liveness; `model_loaded: false` is expected.
2. `GET /v1/storage/health` and `/v1/storage/ready` return 200.
3. `GET /v1/admin/ai/providers` with the internal token and admin owner ID lists
   OpenAI, Groq, Gemini, and Anthropic.
4. A test app has a provider/model configuration and a usable encrypted credential.
5. `GET https://<server1>/api/v1/health` reports `ai_server` and
   `storage_server` connected.
6. A non-production smoke query returns the configured provider/model or an
   explicit error; simulated output is never used in production.

## App connection

Your app talks to Server 1 only:

```
POST /api/v1/users          # register
POST /api/v1/auth/login     # -> access_token + refresh_token
POST /api/v1/brain/query    # Bearer <access_token>
POST /api/v1/files          # multipart upload, Bearer <access_token>
GET  /api/v1/apps           # app catalog (public)
POST /api/v1/apps/me        # authorize an app for this user
```
