# AURA Architecture & Service Boundaries

## 1. Three-Server C++20 Architecture (No Local LLM)

```
                     ┌────────────────────────────────┐
                     │          AURA USER              │
                     │   Web UI / Mobile / Apps        │
                     └───────────────┬────────────────┘
                                     │ HTTPS + JWT
                                     ▼
                     ┌────────────────────────────────┐
                     │     SERVER 1 — AURA CORE        │
                     │     (C++20 / Render Docker)     │
                     │                                 │
                     │ • Registration & PBKDF2 Auth    │
                     │ • JWT & Rate Limiting           │
                     │ • PostgreSQL Platform Registry  │
                     │ • Brain Provisioning Orch.      │
                     │ • App Registry & Permissions    │
                     │ • Encrypted AI Key Vault        │
                     └───────────────┬────────────────┘
                                     │
              ┌──────────────────────┴──────────────────────┐
              │ X-Internal-Token + Verified Identity        │
              ▼                                             ▼
┌───────────────────────────┐                 ┌───────────────────────────┐
│   SERVER 2 — AI RUNTIME   │                 │  SERVER 3 — STORAGE &     │
│        (C++20)            │                 │  BRAIN VAULT ENGINE       │
│                           │                 │        (C++20)            │
│ • External AI APIs ONLY   │   Authorized    │                           │
│   (OpenAI/Gemini/Claude)  ├────────────────►│ • brains/{brain_id}/      │
│ • NO local LLM weights    │  Brain Tool     │ • Private brain.db        │
│ • Context Construction    │  Calls          │ • Documents/Audio/Video   │
│ • Confirmation Gate       │                 │ • Versioning & Backups    │
│ • SQL Verification & Log  │                 │ • Database Inspector      │
└───────────────────────────┘                 └───────────────────────────┘
```

## 2. Per-User Isolation Model

```
AURA_DATA_ROOT/
└── brains/
    ├── brain_pranav_a1b2c3d4/
    │   ├── brain.db                  # Isolated relational SQLite database
    │   ├── storage/
    │   │   ├── documents/
    │   │   ├── images/
    │   │   ├── audio/
    │   │   ├── video/
    │   │   └── uploads/
    │   ├── memories/
    │   ├── exports/
    │   ├── backups/
    │   └── audit_logs/
    └── brain_rahul_e5f6a7b8/
        └── ...
```

## 3. Security Controls

- **Zero cross-user access**: Server 1 resolves `brain_id` exclusively from the authenticated JWT + `brains` table; Server 3 additionally checks `brain_profile.owner_user_id == X-Aura-User-Id` inside `brain.db`.
- **Path traversal prevention**: `validator::is_valid_brain_id` + `validator::safe_join_under_root` canonicalize and enforce root containment.
- **Encrypted AI credentials**: External AI provider API keys are encrypted with AES-256-GCM (`AURA_MASTER_KEY`), stored in Server 1's platform DB, and never logged or written into user `brain.db` files.
- **No local LLM**: Server 2 connects strictly to external AI provider HTTPS APIs.
