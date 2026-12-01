# AURA Calendar (`aura_calendar`) — Android Studio Guide

## Purpose
Dynamic monthly/daily calendar showing scheduled events, AI-framed tomorrow & next-month blocks, tasks due, and hourly Daily Diary entries per date.

## Key Server Capabilities Used
- `GET /api/apps/records` — Load all structured records (`aura_calendar`, `aura_tasks`, `aura_diary`) and group by `payload.due_date`
- `POST /api/apps/records` — Create a new calendar event
- `POST /api/apps/plan-schedule` — Let AURA AI frame tomorrow's or next month's schedule
- `GET /api/brain/timeline` — Fetch chronological Brain activity timeline
- `PUT /api/apps/records/{id}` & `DELETE /api/apps/records/{id}` — Reschedule or cancel events

## AI Schedule Planner Request
```json
POST /api/apps/plan-schedule
{
  "horizon": "tomorrow",
  "goal": "Prepare for Maths exam and finish DBMS assignment"
}
```
Use `"horizon": "next_month"` for 30-day milestone planning.
