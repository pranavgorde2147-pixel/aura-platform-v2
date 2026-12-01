# AURA Notification Hub (`aura_notifications` + Tasks + Calendar) — Android Studio Blueprint

## 1. Why This App Is Needed
When Daily Diary hears *"Maths exam tomorrow"*, Health logs *"Vitamin D at 9 AM"*, and Meetings extracts *"Send report by Friday"*, the user needs **one unified command center** for alerts, tasks, and scheduling—not three separate to-do apps. **AURA Notification Hub** brings together:
- **Auto-generated Alerts** from Daily Diary, Health, and Meetings
- **Task Management** (priorities, due dates, completion tracking)
- **Dynamic Monthly Calendar + AI Schedule Planner** that frames tomorrow's tasks and next month's milestones automatically

---

## 2. Interactive UI & Navigation Design (Jetpack Compose + Material 3)
1. **Alerts & Tasks Feed Tab**:
   - Filter chips: `All`, `Unread Alerts`, `High Priority`, `Pending Tasks`, `Completed`.
   - Swipe-to-complete (`Mark Done`) and swipe-to-dismiss (`Dismiss`) on every card, with priority color tags (`HIGH` red, `MEDIUM` amber, `LOW` teal) and `due_date` + `start_time` chips.
   - `+` FAB to manually add a Task (`aura_tasks`) or Event (`aura_calendar`).
2. **Dynamic Calendar & AI Planner Tab**:
   - Monthly calendar grid highlighting days with scheduled tasks/events.
   - Tapping a date lists all tasks, events, and alerts for that day sorted by `start_time`.
   - Two action buttons at top: **Frame Tomorrow** and **Plan Next Month** (with optional goal input) → shows loading shimmer while AI generates time-blocked tasks & calendar events in `brain.db`.

---

## 3. Server Connection & Auth
- **Headers**: `Authorization: Bearer <JWT>`, `X-Aura-Client-App: aura_notifications`
- **Startup**: `GET /api/apps/aura_notifications/dashboard`

---

## 4. Fetching Data & Reducing Server Load
- **Single Fetch (`GET /api/apps/records`)**: Fetches `aura_notifications`, `aura_tasks`, and `aura_calendar` in **one** call; partition and sort them locally in Kotlin.
- **WorkManager Periodic Sync (15-min minimum)**: Use `PeriodicWorkRequestBuilder<NotifSyncWorker>(15, TimeUnit.MINUTES)` with `NetworkType.CONNECTED` to sync unread alerts and schedule local `NotificationCompat` / `AlarmManager` triggers—never poll every few seconds.

---

## 5. Sending Data to Server
- **Create Task (`POST /api/apps/records`)**:
  ```json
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
- **Mark Done / Reschedule (`PUT /api/apps/records/{id}`)**: `{ "status": "completed" }` or `{ "due_date": "2026-12-03", "start_time": "10:00" }`.
- **Dismiss (`DELETE /api/apps/records/{id}`)**: Soft-deletes the record in `brain.db`.
- **AI Schedule Planner (`POST /api/apps/plan-schedule`)**: `{ "horizon": "tomorrow" | "next_month", "goal": "..." }`.

---

## 6. Complete Feature List
- Unified inbox of cross-app alerts (`aura_notifications`) and tasks (`aura_tasks`)
- Local Android `NotificationCompat` / `AlarmManager` scheduling from Brain records
- Dynamic monthly Calendar with per-day agenda view
- One-tap **Frame Tomorrow** & **Plan Next Month** AI schedule architect
- Full task/alert CRUD (`POST`, `PUT`, `DELETE /api/apps/records`)
