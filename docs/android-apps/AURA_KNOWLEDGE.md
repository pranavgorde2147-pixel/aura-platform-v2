# AURA Knowledge (`aura_knowledge`) — Android Studio Guide

## Purpose
Personal knowledge base, research notes, document vault browser, knowledge graph linker, and version recovery client.

## Key Server Capabilities Used
- `GET /api/brain/memories?q=...&category=...&memory_type=...` — Full-text & category search
- `POST /api/brain/memories` / `PUT /api/brain/memories/{id}` / `DELETE /api/brain/memories/{id}`
- `GET /api/brain/relationships` & `POST /api/brain/relationships` — Connect related notes
- `GET /api/vault/documents`, `POST /api/vault/documents`, `GET /api/vault/documents/{id}/download`
- `GET /api/vault/versions` & `POST /api/vault/versions/{id}/restore` — Restore previous note/doc versions
- `POST /api/vault/export` & `POST /api/vault/backup` — Export JSON or trigger SQLite online backup
