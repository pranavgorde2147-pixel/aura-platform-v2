# AURA Daily Diary (`aura_diary` + Calendar) — Android Studio Blueprint

## 1. Why This App Is Needed
People forget 90% of what they hear in classes, hallway conversations, and daily life—and keeping raw 24/7 audio recordings fills up phone storage fast. **AURA Daily Diary** solves both:
- It listens in **5-minute voice chunks**, converts speech to text on-device, and **immediately deletes the raw audio file** to save space.
- Every **1 hour**, it sends the combined hour transcript to AURA Server 1/2, which summarizes the hour, extracts **key points**, saves an hourly diary entry, and **automatically updates Calendar, Tasks, and Notification Hub** (e.g., *"Teacher said Maths exam tomorrow"*).
- It also lets the user manually write personal reflections and browse every day **hour-by-hour on a Calendar**.

---

## 2. Interactive UI & Navigation Design (Jetpack Compose + Material 3)
1. **Top Status Bar (Live Listener Banner)**:
   - Toggle Switch: **24/7 Voice-to-Text Listener (Active / Paused)** with pulsing microphone indicator, current 5-min chunk timer (`03:42 / 05:00`), and buffered chunks count (`7 / 12 chunks ready for hourly sync`).
   - Button: **Flush Hour Now** (lets user/teacher trigger an immediate AI summary during demo without waiting 60 minutes).
2. **Calendar-Wise Hourly View (Main Screen)**:
   - Interactive **Monthly Calendar** at the top; days with diary entries show a colored dot + entry count.
   - Tapping any date updates the **Hour-by-Hour Timeline** below (`09:00-10:00`, `14:00-15:00`, `20:00-21:00`), each card showing:
     - Hour badge + Topic Title
     - Concise AI Summary
     - Bullet list of **Key Points**
     - Extracted badges (e.g. `Added to Tasks`, `Alert Created`)
3. **Manual Personal Note Bottom Sheet (`+` FAB)**:
   - Date picker, Hour selector, Title, and multiline personal reflection input → **Save Personal Note**.

---

## 3. Server Connection & Auth
- **Headers**: `Authorization: Bearer <JWT>`, `X-Aura-Client-App: aura_diary`
- **Sign-In Only**: `POST /api/auth/login` (no signup).
- **Startup**: `GET /api/apps/aura_diary/dashboard` (fetches `aura_diary` records + alerts + permissions in 1 call).

---

## 4. Fetching Data & Reducing Server Load
- **Single Fetch + Local Grouping**: Call `GET /api/apps/records` once on launch/refresh, cache in `Room`, and filter/group by `payload.due_date` and `payload.start_time` locally on Android so tapping different calendar dates makes **zero** extra network calls!
- **Auto-Delete Audio Locally**: Delete `.m4a`/`.wav` immediately after `SpeechRecognizer` finishes each 5-minute chunk—never upload raw 24/7 audio to Server 3.

---

## 5. Sending Data to Server (Batching & Offline Queue)
- **Hourly Batch Ingestion (`POST /api/apps/ingest`)**:
  Instead of 12 API calls per hour (one every 5 min), store the 5-min text chunks in `Room` and send **1 single request per hour**:
  ```json
  {
    "source_app": "aura_diary",
    "date": "2026-12-01",
    "hour_slot": "14:00-15:00",
    "chunks": [
      "14:00-14:05: Teacher said tomorrow is Maths exam at 9 AM.",
      "14:05-14:10: Complete DBMS assignment before 5 PM."
    ]
  }
  ```
- **Manual Personal Note (`POST /api/apps/records`)**:
  ```json
  {
    "app_id": "aura_diary",
    "record_type": "manual_entry",
    "title": "Evening Reflection (20:00)",
    "category": "Diary",
    "summary": "Revised normalization and B-Trees.",
    "payload": {
      "due_date": "2026-12-01",
      "start_time": "20:00",
      "hour_slot": "20:00-21:00",
      "summary": "Revised normalization and B-Trees.",
      "status": "logged"
    }
  }
  ```
- **Offline Outbox**: If upload fails, `WorkManager` retries when back online.

---

## 6. Complete Feature List
- 5-minute foreground-service voice-to-text chunking + immediate audio file deletion
- 1-hour batch AI summarization & key-point extraction (`POST /api/apps/ingest`)
- Automatic cross-app extraction into `aura_calendar`, `aura_tasks`, and `aura_notifications`
- Manual personal diary entries + edit/delete (`PUT/DELETE /api/apps/records/{id}`)
- Interactive Calendar-wise hour-by-hour timeline viewer
