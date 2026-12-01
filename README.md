# AURA — Personal AI Operating System (C++20)

AURA is a three-server, C++20 Personal AI Operating System where every registered user receives an isolated Personal Brain (`brain.db` SQLite database + private storage namespace), an AI Identity, connected applications, a full Vault Manager, and a DBMS **Database Inspector** for live schema, record, and SQL verification demos.

## Key Architectural Guarantees

1. **All Three Servers Built in C++20**:
   - `server-1/` — **AURA Core & API Gateway** (Auth, JWT, PostgreSQL Platform DB, Brain Provisioning Orchestration, App Registry, Rate Limiting, Web UI)
   - `server-2/` — **AI Server & Personal Brain Runtime** (External AI provider adapters for OpenAI, Gemini, Anthropic; Brain context builder; authorized tool executor; destructive action confirmation gate; **zero local LLMs**)
   - `server-3/` — **Storage Server & Per-Brain Vault Engine** (`brains/{brain_id}/brain.db` + isolated `storage/`, versioning, export/import, SQLite online backups, Database Inspector)
2. **Render Deployment Ready**:
   - `server-1/Dockerfile` compiles and serves Server 1 on Render's `PORT` (`0.0.0.0`), connecting to Render PostgreSQL (`DATABASE_URL`) and authenticated `SERVER_2_URL` / `SERVER_3_URL`.
   - Note: Instead of Drogon + libpqxx (which frequently hit 512MB RAM OOM limits during Docker builds on Render Free), AURA uses lightweight `cpp-httplib` + `libpq` + `nlohmann/json` + `libcurl` + `OpenSSL` + `SQLite3`, compiling cleanly in seconds.

## Quick Local Build & Run

```bash
cmake -S . -B build -DCMAKE_BUILD_TYPE=Release
cmake --build build -j"$(nproc)"
ctest --test-dir build --output-on-failure
./scripts/start_local.sh
```

Then open `http://localhost:10000` in your browser!

## Docker Compose (PostgreSQL + All 3 C++ Servers)

```bash
docker compose up --build
```

## Deploying Server 1 to Render

1. Push this repository to GitHub.
2. On Render, create a **PostgreSQL** instance (`aura-platform-db`) and copy its Internal/External `DATABASE_URL`.
3. Create a **Web Service** -> Runtime: **Docker** -> Dockerfile Path: `./server-1/Dockerfile`, Docker Context: `.`.
4. Set Environment Variables on Render:
   - `PORT=10000`
   - `AURA_ENV=production`
   - `DATABASE_URL=<Render PostgreSQL connection string>`
   - `JWT_SECRET=<random 64-char hex>`
   - `INTERNAL_SERVICE_TOKEN=<random 64-char hex>`
   - `AURA_MASTER_KEY=<random 32-char+ secret>`
   - `SERVER_2_URL=<URL of deployed Server 2>`
   - `SERVER_3_URL=<URL of deployed Server 3>`
5. Render will auto-build via Docker, expose `/health` and `/ready`, and serve both the API Gateway and AURA Web OS UI.
