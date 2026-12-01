# AURA Meetings (`aura_meetings`) — Android Studio Guide

## Purpose
Captures meeting transcripts/audio, extracts summaries, decisions, and action items (auto-creating Tasks & Notification Hub alerts), and links tasks to the original meeting in the Brain knowledge graph.

## Key Server Capabilities Used
- `GET /api/apps/aura_meetings/dashboard`
- `POST /api/apps/ingest` (`source_app: "aura_meetings"`) — AI extracts decisions, action items (`aura_tasks`), and follow-up alerts (`aura_notifications`)
- `POST /api/vault/documents` (`media_type: "audio"` or `"documents"`, `category: "Meetings"`) — Store meeting recordings or PDFs
- `POST /api/brain/relationships` — Link meeting memory ID to resulting task memory ID (`relation_type: "produced_action_item"`)
- `POST /api/brain/chat` — Ask *"Find all meetings where we discussed AURA and summarize decisions"*
