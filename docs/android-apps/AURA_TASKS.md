# AURA Tasks (`aura_tasks`) — Android Studio Guide

## Purpose
Manages personal tasks, assignments, and action items—including tasks automatically extracted from Daily Diary and Meetings.

## Key Server Capabilities Used
- `GET /api/apps/aura_tasks/dashboard` — Fetch tasks, notifications & permissions
- `POST /api/apps/records` — Create a structured task (`due_date`, `start_time`, `priority`, `status`)
- `PUT /api/apps/records/{id}` — Mark task `completed` or update due date/priority
- `DELETE /api/apps/records/{id}` — Delete task
- `POST /api/brain/chat` (`source_app: "aura_tasks"`) — Natural-language task management

## Task Payload Schema
```json
POST /api/apps/records
{
  "app_id": "aura_tasks",
  "record_type": "task",
  "title": "Submit DBMS Assignment",
  "category": "Tasks",
  "summary": "Complete normalization & ER diagram",
  "payload": {
    "due_date": "2026-12-02",
    "start_time": "17:00",
    "priority": "high",
    "status": "pending"
  }
}
```
