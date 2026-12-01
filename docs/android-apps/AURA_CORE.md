# AURA Core (`aura_core`) — Android Studio Guide

## Purpose
The **only** AURA app allowed to create new accounts (`POST /api/auth/register` with `client_app: "aura_core"`), manage AI provider keys, control per-app permissions, inspect every app's vault data, and access the **Special Document Vault** (`SpecialVault` — Aadhaar card, PAN, Passport, Land/Property deeds). Other apps cannot see `SpecialVault` or answer questions about those documents.

## Key Server Capabilities Used
- **Auth & Provisioning (Core Exclusive)**: `POST /api/auth/register` (`client_app: "aura_core"`), `POST /api/auth/login`, `GET /api/auth/me`, `DELETE /api/account/brain`
- **Special Document Vault (Core Exclusive)**: `POST /api/vault/special-documents` (multipart photo/PDF + `doc_label` + `doc_details`), `GET /api/vault/documents?category=SpecialVault`
- **Full Cross-App Management**: `GET /api/apps`, `PUT /api/apps/{app_id}/permissions`, `GET /api/apps/records` (all apps)
- **Discovery**: `GET /api/apps/bootstrap`
- **Brain Chat & Confirmation**: `POST /api/brain/chat`, `POST /api/brain/chat/confirm`
- **Memories, Preferences & Graph**: `GET/POST /api/brain/memories`, `PUT/DELETE /api/brain/memories/{id}`, `GET/POST /api/brain/preferences`, `GET/POST /api/brain/relationships`, `GET /api/brain/timeline`
- **Private Vault**: `GET/POST /api/vault/documents`, `GET /api/vault/documents/{id}/download`, `PUT/DELETE /api/vault/documents/{id}`, `GET /api/vault/versions`, `POST /api/vault/versions/{id}/restore`, `POST /api/vault/export`, `POST /api/vault/backup`
- **AI Settings**: `GET/PUT /api/settings/ai-provider` (keys encrypted with AES-256-GCM on Server 1)
- **Database Inspector**: `GET /api/inspector/my-brain/tables`, `GET /api/inspector/my-brain/tables/{table}`, `GET /api/inspector/my-brain/activity` (plus `/api/inspector/brains` for `admin`)

## Android Implementation Notes
- On `POST /api/brain/chat`, if `data.pending_confirmation.confirmation_token` is non-empty, display a Material `AlertDialog` showing `pending_confirmation.message` and call `POST /api/brain/chat/confirm` only when the user taps **Confirm**.
- Always send `local_time` (`HH:mm`) in chat requests so AURA's Wellness & Sleep Guard works accurately.
