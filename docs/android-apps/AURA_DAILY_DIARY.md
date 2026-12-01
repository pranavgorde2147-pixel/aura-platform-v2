# AURA Daily Diary (`aura_diary` + Calendar) — Android Studio Guide

## Purpose
Listens in 5-minute voice segments, converts audio to text on-device (then deletes raw audio files to save storage), and sends each completed **1-hour transcript batch** to AURA. Server 2 summarizes the hour, extracts key points, saves the hourly diary record, and auto-updates Calendar, Tasks, and Notification Hub. Also includes a **built-in Calendar-wise Hourly View** and manual personal diary entry form.

## Key Server Capabilities Used
- `GET /api/apps/aura_diary/dashboard` — Load diary records, alerts & permissions on startup
- `POST /api/apps/ingest` — Send 1-hour `chunks[]` (5-min transcripts) for AI summarization & cross-app extraction
- `POST /api/apps/records` — Save a manual personal diary entry
- `GET /api/apps/records` — Fetch `aura_diary` + `aura_calendar` records to render the **Calendar-wise Hourly View**
- `PUT /api/apps/records/{id}` & `DELETE /api/apps/records/{id}` — Edit or delete an entry

## Android Implementation Blueprint
1. **WorkManager 5-Min / 1-Hour Pipeline**:
   - Record 5-minute audio → transcribe to text → append to `Room` DB → **delete `.m4a`/`.wav` file immediately**.
   - Every 60 minutes, collect the chunks for `hour_slot` (e.g. `"14:00-15:00"`) and call:
   ```http
   POST /api/apps/ingest
   Authorization: Bearer <JWT>
   Content-Type: application/json

   {
     "source_app": "aura_diary",
     "date": "2026-12-01",
     "hour_slot": "14:00-15:00",
     "chunks": [
       "14:00-14:05: Teacher announced Maths exam tomorrow at 9 AM.",
       "14:05-14:10: Also submit DBMS assignment before 5 PM."
     ]
   }
   ```
2. **Manual Personal Entry**:
   ```json
   POST /api/apps/records
   {
     "app_id": "aura_diary",
     "record_type": "manual_entry",
     "title": "Evening Reflection (20:00)",
     "category": "Diary",
     "summary": "Studied normalization and revised B-Trees.",
     "payload": {
       "due_date": "2026-12-01",
       "start_time": "20:00",
       "hour_slot": "20:00-21:00",
       "summary": "Studied normalization and revised B-Trees.",
       "status": "logged"
     }
   }
   ```
3. **Built-in Calendar-Wise Hourly View**: Render a monthly `CalendarView` / Compose calendar grid. Tapping any `YYYY-MM-DD` date filters `aura_diary` and `aura_calendar` records by `payload.due_date` and sorts them by `payload.start_time` to show hour-by-hour summaries, key points, and events for that day.
