# AURA Health (`aura_health`) — Android Studio Blueprint

## 1. Why This App Is Needed
Fitness trackers, water apps, pill reminders, and medical PDFs are usually disconnected—and none of them talk to your study or work schedule. **AURA Health** acts as your **Personal Doctor & Fitness Companion**:
- Tracks **gym workouts, water intake, steps, sleep hours, medical reports, and medicine timings** in your Brain.
- Automatically creates **Notification Hub reminders** when you add a medicine schedule.
- Shares wellness context across apps—so if you slept `< 6` hours or it's late at night, **AURA Study** and **AURA Home** proactively warn you to rest, and Personal Doctor tailors food & gym advice to your medical reports.

---

## 2. Interactive UI & Navigation Design (Jetpack Compose + Material 3)
1. **Today's Wellness Dashboard**:
   - Circular progress rings for **Water (ml)** (`+250ml` / `+500ml` quick-tap buttons), **Steps** (synced from Android `Sensor.TYPE_STEP_COUNTER`), and **Sleep (hours)**.
   - **Gym & Workout Card**: Log exercise, sets/reps, or workout type (`Push Day`, `Cardio`).
2. **Medicine & Alerts Tab**:
   - List of active medicines with dosage & time (`09:00`, `21:00`).
   - `+ Add Medicine` dialog saves to `aura_health` **and** auto-posts an `aura_notifications` alert so the user never misses a dose.
3. **Medical Reports Vault Tab**:
   - Upload lab reports / prescriptions (Camera/Gallery/PDF) into Vault category `Health`.
   - View & download stored reports anytime.
4. **Personal Doctor AI Chat Tab**:
   - Quick-prompt chips: *"What should I eat today?"*, *"Safe gym workout for me?"*, *"Analyze my sleep & hydration"*.
   - Displays AI guidance grounded in the user's real medical reports & health logs (with informational disclaimer).

---

## 3. Server Connection & Auth
- **Headers**: `Authorization: Bearer <JWT>`, `X-Aura-Client-App: aura_health`
- **Startup**: `GET /api/apps/aura_health/dashboard` (loads health records, medicine alerts & permissions in 1 call).

---

## 4. Fetching Data & Reducing Server Load
- **Local Step Accumulation**: Read Android hardware step sensor locally and sync to Server 1 **once per hour or end-of-day** (or on pull-to-refresh), NOT on every step!
- **Cache Medical Reports List**: Store `GET /api/vault/documents?category=Health` metadata in `Room` and only download PDFs/images when the user taps **View**.

---

## 5. Sending Data to Server
- **Log Health Metric (`POST /api/apps/records`)**:
  ```json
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
- **Log Medicine + Auto-Alert**: Post the `aura_health` record (`record_type: "medicine"`, `start_time: "09:00"`), plus a matching `aura_notifications` record (`priority: "high"`).
- **Upload Medical Report (`POST /api/vault/documents`)**: Multipart upload with `category="Health"`, `media_type="documents"` (or `"images"`).
- **Ask Personal Doctor (`POST /api/brain/chat`)**: `{ source_app: "aura_health", local_time: "22:30", message: "..." }`.

---

## 6. Complete Feature List
- Water, Steps, Sleep, and Gym workout tracking
- Medicine timing tracker with automatic Notification Hub alerts
- Medical report & prescription upload/download in private Health Vault
- Personal Doctor AI chat tailored to stored medical conditions, workouts & diet
- Cross-app Sleep & Wellness Guard (informs Study AI & Home when sleep is low or it's late)
