# AURA Health (`aura_health`) — Android Studio Guide

## Purpose
Personal doctor & fitness companion tracking gym workouts, water intake, steps, sleep hours, medical reports (PDF/images), and medicine timings. Medicine schedules auto-create Notification Hub alerts, and low sleep/medical records inform Study AI and other apps.

## Key Server Capabilities Used
- `GET /api/apps/aura_health/dashboard` — Fetch health logs, alerts & preferences
- `POST /api/apps/records` — Log `sleep`, `water`, `steps`, `gym`, `medicine`, `medical_report`
- `POST /api/vault/documents` — Upload medical report PDFs/lab images into category `Health`
- `GET /api/vault/documents?category=Health` & `GET /api/vault/documents/{id}/download`
- `POST /api/brain/chat` (`source_app: "aura_health"`) — Ask Personal Doctor for food/diet/gym advice based on medical reports

## Payloads
### 1. Log Sleep / Water / Steps / Gym
```json
POST /api/apps/records
{
  "app_id": "aura_health",
  "record_type": "sleep",
  "title": "SLEEP: 4.5 hours",
  "category": "Health",
  "summary": "sleep: 4.5 hours",
  "payload": {
    "metric_type": "sleep",
    "value": "4.5 hours",
    "due_date": "2026-12-01",
    "status": "logged"
  }
}
```
### 2. Log Medicine + Auto-Alert in Notification Hub
Send the `aura_health` record **and** an `aura_notifications` record (`priority: "high"`, `start_time: "09:00"`).
### 3. Ask Personal Doctor
```json
POST /api/brain/chat
{
  "source_app": "aura_health",
  "local_time": "22:30",
  "message": "What food should I eat today based on my medical report and gym workout?"
}
```
