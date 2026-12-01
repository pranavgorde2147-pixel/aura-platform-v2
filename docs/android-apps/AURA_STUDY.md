# AURA Study (`aura_study`) — Android Studio Blueprint

## 1. Why This App Is Needed
Standard AI chatbots don't know what you studied yesterday, what exam your teacher just announced in class, or whether you only slept 4 hours last night. **AURA Study** is a context-aware personal tutor:
- Remembers your exact study progress across sessions (`memories` table).
- Reads your **Daily Diary** & **Calendar** to proactively remind you of urgent exams or assignments (e.g., *"Before we study DBMS, reminder: your Maths exam is tomorrow!"*).
- Reads **AURA Health** & your local time to warn you if it's late or you're sleep-deprived.

---

## 2. Interactive UI & Navigation Design (Jetpack Compose + Material 3)
1. **Study Home & Context Banner**:
   - Top **Proactive Alert Strip** (pulled from `notifications` in dashboard): highlights upcoming exams/assignments (e.g. `Maths Exam Tomorrow • High Priority`).
   - **Resume Last Topic** card showing your latest `Knowledge` study memory.
2. **AI Tutor Chat Screen**:
   - Subject chips (`DBMS`, `OS`, `Maths`, `DSA`) + interactive Q&A chat bubbles with Markdown/code formatting.
   - **"Mark Topic Completed & Save Progress"** button right under any AI lesson → saves a structured progress memory so AURA picks up from the next topic tomorrow.
3. **Study Plan & Notes Tab**:
   - View saved study notes (`GET /api/brain/memories?category=Knowledge`).
   - **"Generate Exam Study Plan"** button calling `POST /api/apps/plan-schedule`.

---

## 3. Server Connection & Auth
- **Headers**: `Authorization: Bearer <JWT>`, `X-Aura-Client-App: aura_study`
- **Startup**: `GET /api/apps/aura_study/dashboard` (returns study records, unread exam alerts, and permissions in 1 call).

---

## 4. Fetching Data & Reducing Server Load
- **Reuse `conversation_id`**: Keep `conversation_id` in `ViewModel` state during an active study session so Server 2 only loads the recent turns instead of creating duplicate conversations.
- **Cache Notes**: Load `GET /api/brain/memories?category=Knowledge&limit=30` into `Room` and refresh on pull-down.

---

## 5. Sending Data to Server
- **Study Chat (`POST /api/brain/chat`)**:
  Always include `source_app: "aura_study"` and `local_time` (`"HH:mm"`):
  ```json
  {
    "source_app": "aura_study",
    "conversation_id": 12,
    "local_time": "23:45",
    "message": "Teach me DBMS Normalization"
  }
  ```
- **Save Study Progress (`POST /api/brain/memories`)**:
  ```json
  {
    "title": "DBMS Progress: Normalization Completed",
    "content": "Finished 1NF, 2NF, 3NF, BCNF. Next topic: Indexing & B+ Trees.",
    "category": "Knowledge",
    "memory_type": "long_term",
    "source_app": "aura_study",
    "importance": 8
  }
  ```

---

## 6. Complete Feature List
- Interactive AI tutor grounded in your Personal Brain
- Cross-session study progress memory & topic resumption
- Proactive exam/assignment reminders from Daily Diary
- Proactive late-night & low-sleep wellness warnings from AURA Health
- One-tap study schedule generation (`POST /api/apps/plan-schedule`)
