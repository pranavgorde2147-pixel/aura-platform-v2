# AURA Study (`aura_study`) — Android Studio Guide

## Purpose
Personal AI tutor and exam-prep companion connected to the user's Brain. Remembers past study progress across sessions and proactively warns the user about upcoming exams (from Daily Diary) or low sleep/late-night fatigue (from AURA Health).

## Key Server Capabilities Used
- `GET /api/apps/aura_study/dashboard`
- `POST /api/brain/chat` (`source_app: "aura_study"`, includes `local_time` in `HH:MM`)
- `POST /api/brain/memories` — Save completed topics so future sessions resume seamlessly
- `GET /api/brain/memories?category=Knowledge` — Show saved study notes & progress
- `POST /api/apps/plan-schedule` — Frame tomorrow's or next month's study plan

## Android Implementation
```json
POST /api/brain/chat
{
  "source_app": "aura_study",
  "conversation_id": 0,
  "local_time": "23:45",
  "message": "Teach me DBMS Normalization"
}
```
- Always send `local_time` (`SimpleDateFormat("HH:mm", Locale.getDefault())`) so Server 2 triggers late-night sleep/wellness reminders when appropriate.
- When a topic is completed, persist progress via `POST /api/brain/memories` (`category: "Knowledge"`, `memory_type: "long_term"`).
