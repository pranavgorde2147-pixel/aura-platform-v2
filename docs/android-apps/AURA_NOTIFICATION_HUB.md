# AURA Notification Hub (`aura_notifications`) — Android Studio Guide

## Purpose
Centralized alert & reminder center aggregating urgent items auto-created by Daily Diary (exams, meetings, assignments), Health (medicine timings), and Schedule Planner.

## Key Server Capabilities Used
- `GET /api/apps/aura_notifications/dashboard` — Fetch all `aura_notifications` + permissions
- `GET /api/apps/records?app_id=aura_tasks` — Fetch active tasks alongside alerts
- `PUT /api/apps/records/{id}` — Mark alert/task as `completed` or `read`
- `DELETE /api/apps/records/{id}` — Dismiss alert

## Android WorkManager Sync
Every 15 minutes (or on push/refresh), call `GET /api/apps/records?app_id=aura_notifications`:
- Filter records where `payload.status == "unread"`
- Sort by `payload.priority` (`high` → `medium` → `low`) and `payload.due_date` + `payload.start_time`
- Schedule Android `NotificationCompat` / `AlarmManager` reminders at `payload.start_time`.
- On user tap **"Done"**:
  ```json
  PUT /api/apps/records/{id}
  { "status": "completed" }
  ```
