# AURA Notification Hub (`aura_notifications` + Tasks + Calendar) — Android Studio Guide

## Purpose
Unified **Alerts, Tasks & Dynamic Schedule Hub**. Aggregates urgent alerts auto-created by Daily Diary (exams, meetings, assignments) and Health (medicine timings), manages your **Tasks**, and includes the **Dynamic Calendar + AI Schedule Planner** (framing tomorrow's tasks and next month's schedule).

## Key Server Capabilities Used
- `GET /api/apps/aura_notifications/dashboard` — Fetch alerts & permissions
- `GET /api/apps/records` — Fetch `aura_notifications`, `aura_tasks`, and `aura_calendar` records in one call
- `POST /api/apps/records` — Manually add a task (`aura_tasks`) or calendar event (`aura_calendar`)
- `PUT /api/apps/records/{id}` — Mark alert or task as `completed` / `read`, or reschedule `due_date` / `start_time`
- `DELETE /api/apps/records/{id}` — Dismiss alert or delete task
- `POST /api/apps/plan-schedule` — Let AURA AI frame tomorrow's (`"tomorrow"`) or next month's (`"next_month"`) schedule & tasks

## Payloads
### 1. Create a Task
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
### 2. Frame Tomorrow / Next Month Schedule
```json
POST /api/apps/plan-schedule
{
  "horizon": "tomorrow",
  "goal": "Prepare for Maths exam and finish DBMS assignment"
}
```
*(Use `"horizon": "next_month"` for 30-day milestone scheduling.)*
### 3. Mark Alert or Task Done
```json
PUT /api/apps/records/{id}
{ "status": "completed" }
```
### 4. Android WorkManager Notifications
Every 15 minutes, sync `aura_notifications` + `aura_tasks` where `payload.status != "completed"`, sort by `priority` (`high` → `medium` → `low`) and `due_date` + `start_time`, and schedule local Android notifications via `NotificationCompat` / `AlarmManager`.
