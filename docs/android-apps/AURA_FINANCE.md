# AURA Finance (`aura_finance`) — Android Studio Guide

## Purpose
Personal expense, budget, and financial document tracker connected to the Brain Vault.

## Key Server Capabilities Used
- `GET /api/apps/aura_finance/dashboard`
- `POST /api/apps/records` (`app_id: "aura_finance"`, `record_type: "expense" | "budget"`)
- `POST /api/vault/documents` (`category: "Finance"`) — Upload receipts, invoices, bank statements
- `PUT /api/vault/documents/{id}` — Move or rename financial documents
- `POST /api/brain/chat` (`source_app: "aura_finance"`) — Ask *"Summarize my expenses this month"*
