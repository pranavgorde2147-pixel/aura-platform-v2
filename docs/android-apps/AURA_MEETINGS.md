# AURA Meetings (`aura_meetings`) — Android Studio Blueprint

## 1. Why This App Is Needed
Meetings produce decisions and action items that usually get lost in notes or audio files. **AURA Meetings** turns every meeting into connected Personal Brain knowledge:
- Extracts **decisions, summaries, and action items** automatically via AI.
- Pushes action items straight into **`aura_tasks`** and **`aura_notifications`**.
- Links each generated task back to the original meeting in **`memory_relationships`** so you always know *why* a task exists and *who* decided it.

---

## 2. Interactive UI & Navigation Design (Jetpack Compose + Material 3)
1. **Meetings List & Search Tab**:
   - Search bar (*"Find all meetings about AURA project"*) + meeting cards showing Date, Title, Decision count, and Action Item badges.
2. **Record / Paste Transcript Screen**:
   - Live audio recorder (with on-device/cloud speech-to-text) OR transcript paste box.
   - **"Extract Summary, Decisions & Tasks"** button → calls `POST /api/apps/ingest` (`source_app: "aura_meetings"`).
   - Toggle: **Also archive audio/PDF in Vault** (`POST /api/vault/documents`, `category: "Meetings"`).
3. **Meeting Detail & Linked Tasks Screen**:
   - Shows AI Summary, Key Decisions, Linked Tasks (`memory_relationships`), and **Ask AI About This Meeting**.

---

## 3. Server Connection & Auth
- **Headers**: `Authorization: Bearer <JWT>`, `X-Aura-Client-App: aura_meetings`
- **Startup**: `GET /api/apps/aura_meetings/dashboard`

---

## 4. Fetching Data & Reducing Server Load
- **Text-First Sync**: Send transcribed text via `/api/apps/ingest` instead of uploading large raw `.wav`/`.mp3` files unless the user explicitly enables audio archiving.
- **Lazy Audio Download**: Only download archived meeting audio (`GET /api/vault/documents/{id}/download`) when the user taps **Play**.

---

## 5. Sending Data to Server
- **Auto-Extract Meeting (`POST /api/apps/ingest`)**:
  ```json
  {
    "source_app": "aura_meetings",
    "date": "2026-12-01",
    "hour_slot": "15:00-16:00",
    "content": "Team decided to deploy Server 1 on Render. Pranav will test Groq API by tomorrow 5 PM."
  }
  ```
- **Link Meeting Memory to Task Memory (`POST /api/brain/relationships`)**:
  ```json
  {
    "source_memory_id": 14,
    "target_memory_id": 15,
    "relation_type": "produced_action_item",
    "source_app": "aura_meetings"
  }
  ```
- **Query Past Meetings (`POST /api/brain/chat`)**: `{ source_app: "aura_meetings", message: "Summarize decisions from our AURA meetings" }`.

---

## 6. Complete Feature List
- Meeting transcript capture & optional audio/PDF archival in Vault
- AI extraction of summaries, decisions, tasks (`aura_tasks`) & alerts (`aura_notifications`)
- Knowledge graph linking (`memory_relationships`) between meetings and tasks
- Natural-language meeting search & decision summarization
