# AURA — Personal AI Operating System (Presentation Deck)

> **Format:** Slide-by-slide Markdown presentation (ready to import into Marp, Slidev, Notion, or convert to `.pptx`/PDF)

---

## Slide 1: Title Slide
# **AURA — Personal AI Operating System**
### *An Isolated, Cross-App, Memory-First AI Ecosystem Built in C++20 & Kotlin (Jetpack Compose)*

- **Tagline:** *Your Personal Brain, Your 8 Specialized Apps, Zero Local LLMs, Total Privacy.*
- **Stack:** C++20 (`cpp-httplib`, `SQLite3`, `libpq`, `OpenSSL`, `libcurl`) • Kotlin + Jetpack Compose (Material 3) • Google ML Kit (Offline OCR) • Chrome/Firefox Extension (Manifest V3) • Render Cloud + PostgreSQL

---

## Slide 2: The Problem with Normal AI Apps
Why standard AI chat apps (ChatGPT, Gemini, Claude) fall short for personal productivity:
1. **Stateless & Siloed:** Every chat lives in an isolated thread with no structured database of your meetings, health, expenses, or study goals.
2. **No Cross-App Action:** Talking about an exam or flight in one place doesn't update your calendar, tasks, or reminders.
3. **Zero Traceability:** You don't know *which* personal records the AI read to answer your question.
4. **Cloud-Dependent Capture:** Most apps can't transcribe meetings automatically or extract text from images offline on-device.

**AURA's Solution:** Give every user a **private relational SQLite Brain (`brain.db`)** connected to **8 specialized Android apps**, a **Web OS**, and a **Meeting Browser Extension**.

---

## Slide 3: High-Level 3-Server C++20 Architecture
```mermaid
flowchart TD
    U["User Clients: 8 Android Apps + Web OS + Chrome/Firefox Extension"] -->|"HTTPS + JWT + SSE"| S1
    S1["SERVER 1: AURA Core & API Gateway (C++20 / Render)"] -->|"X-Internal-Token + User/Brain ID"| S2["SERVER 2: AI Runtime & Tool Executor (C++20)"]
    S1 -->|"X-Internal-Token + User/Brain ID"| S3["SERVER 3: Brain Vault & Storage Engine (C++20)"]
    S2 -->|"Parallel std::async Brain Context"| S3
    S2 -->|"External HTTPS APIs (OpenAI / Gemini / Groq / Claude)"| LLM["External LLM Providers (No Local LLM)"]
    S1 -->|"Platform Auth & App Registry"| PG["PostgreSQL / SQLite Platform DB"]
    S3 -->|"Per-User Isolated SQLite + Files"| DB["data/brains/{brain_id}/brain.db"]
```

- **Server 1 (API Gateway & Orchestrator):** JWT auth, PBKDF2 password hashing, rate limiting, CORS, SSE streaming (`/api/brain/chat/stream`), PPTX/DOCX/PDF extractor (`/api/notebooks/extract`), and parallel dashboard aggregation.
- **Server 2 (AI Runtime & Agentic Tool Executor):** External LLM provider adapters (polymorphic `IAiProvider`), parallel Brain context builder (`std::async`), 15+ backend tools (`web_search`, `fetch_url`, `create_app_record`, `link_memories`, etc.), and confirmation gate for destructive deletes.
- **Server 3 (Personal Brain Vault Engine):** Strict per-user SQLite isolation (`brains/{brain_id}/brain.db`), versioning, backups, and live Database Inspector.

---

## Slide 4: Security, Privacy & Performance Engineering
### Security Guarantees
- **Per-User Brain Isolation:** Server 1 resolves `brain_id` strictly from the authenticated JWT; Server 3 verifies `owner_user_id == X-Aura-User-Id` on every query.
- **Encrypted AI Key Vault:** User API keys (OpenAI, Gemini, Groq, Anthropic) are encrypted with **AES-256-GCM** (`AURA_MASTER_KEY`) and never stored in `brain.db`.
- **SSRF & Path Traversal Protection:** `fetch_url` blocks localhost/private IP ranges; `safe_join_under_root` enforces vault containment.
- **SQLite Audit Trail:** Every AI reply returns `audit_trail` showing exact Brain tables and record counts read (e.g., `memories: 12 • app_records:aura_meetings: 3`).

### Performance & Resilience
- **Parallel Context Fetching:** `BrainClient::build_brain_context` fetches summary, preferences, memories, documents, timeline, and app records concurrently via `std::async` (~6x faster).
- **Render Cold-Start Resilience:** Progressive `502`/`503`/`504` retry backoff across Server 1, Web UI, Extension, and all 8 Android apps + background warmup ping on login.

---

## Slide 5: The 8 Android Companion Apps (Jetpack Compose + Material 3)
1. **AURA Core (`com.aura.core`)** — Central Brain chat, Special Document Vault, Ecosystem Permissions, Brain Memories, AI Settings, and **SSO Provider (`AuraSsoProvider`)**.
2. **AURA Meetings (`com.aura.meetings`)** — Meeting summaries, key decisions, action items, **tappable speaker chips** (*"Tap Rahul to see everything Rahul said"*), and Meeting Q&A.
3. **AURA Daily Diary (`com.aura.diary`)** — 24/7 hourly voice/text diary, calendar view, and automatic task/alert extraction.
4. **AURA Study (`com.aura.study`)** — Isolated subject notebooks, Pomodoro timer, study goals, and **auto-generated Flashcards & Quizzes**.
5. **AURA Health (`com.aura.health`)** — Hydration, steps, sleep, workouts, medicine reminders, medical report uploads, and Personal Doctor AI guard.
6. **AURA Finance (`com.aura.finance`)** — Expense logging with live **Total Tracked Expenses (₹)**, receipt vault, and budget advice.
7. **AURA Travel (`com.aura.travel`)** — Trip planner, date tracking, and ticket/boarding-pass vault.
8. **AURA Notification Hub (`com.aura.notifications`)** — Cross-app unified alerts, task completion, and **15-min background `WorkManager` notifications**.

---

## Slide 6: AURA Meetings Agent (Chrome & Firefox Extension)
*Never miss a meeting again — AURA attends, transcribes, and summarizes on your behalf.*

- **Live Google Meet Caption Capture:** Automatically turns on captions, attributes every line to the speaker (`[time] Speaker: text`), and handles caption revisions/scrolling (`caption_tracker.js`).
- **Tappable Speaker Filter:** Tap any participant's name in the extension popup or Android app to filter everything that person said.
- **Retrying Outbox Sync:**
  1. `POST /api/apps/records` → Stores verbatim speaker-attributed transcript in `aura_meetings`.
  2. `POST /api/apps/ingest` → Summarizes into `meeting_summary` (key points, decisions, action items), `aura_diary`, `memories`, `aura_calendar`, `aura_tasks`, and `aura_notifications`.
- **Ask AURA Anything:** Persistent `conversation_id` memory lets you ask follow-up questions about any meeting you missed.

---

## Slide 7: Offline OCR, PPTX Extractor & Isolated Notebooks
### 1. On-Device Offline OCR (All 8 Apps)
- Powered by **Google ML Kit Text Recognition (`com.google.mlkit:text-recognition:16.0.1`)**.
- Runs **100% offline on-device**—scan handwritten notes, whiteboards, receipts, or medical reports with zero network latency.

### 2. Backend PPTX / DOCX / PDF / Text Converter
- `POST /api/notebooks/extract` accepts `.pptx`, `.docx`, `.pdf`, `.txt`, `.md`, `.csv`.
- Extracts slide-by-slide text (`--- Slide 1 --- ...`) from `.pptx` XML archives and paragraphs from `.docx`/`pdftotext` directly on the server.

### 3. Isolated Notebook Environments
- Every Notebook (`nb_<id>`) has its own **custom environment prompt** (e.g., *"Strict Exam Tutor"*) and **isolated sources**.
- Server 2 scopes `brain_ctx` strictly to that Notebook's sources—zero cross-notebook leakage.
- **One-Tap Study Pipeline:** `POST /api/notebooks/generate-study` turns any Notebook's PPT/OCR sources into interactive flashcards saved straight to **AURA Study**.

---

## Slide 8: Standard AI Features + AURA's Unique Differentiators
| Standard AI Features (Included) | Unique AURA Ecosystem Features |
|---|---|
| **SSE Token Streaming** (`POST /api/brain/chat/stream`) | **Cross-App Causal Graph & IFTTT Triggers** (Meeting → Travel, Finance, Calendar, Tasks, Alerts) |
| **Multi-Thread Sidebar** (Search, Pin, Delete, Auto-Title) | **Proactive 30s Daily Briefing** (`GET /api/brain/briefing`) |
| **Rich Rendering** (Markdown Tables, Copyable Code Blocks) | **Standing Personal Rules Engine** (e.g., *"No study after 11 PM"*) enforced across all apps |
| **Message Actions** (Edit & Resend, Thumbs, Share/Export, TTS) | **Local-First Offline Queue (`AuraOfflineOutbox`)** + Auto-Sync |
| **Hands-Free Voice Mode** (Speech-to-Text + Auto-TTS) | **Single Sign-On (`AuraSsoProvider`)** across all 8 apps |
| **Web Search & Live URL Reader** (`web_search`, `fetch_url`) | **Android Share Sheet (`ACTION_SEND`)** + **Home-Screen Widgets** + **Clickable App Citations** |

---

## Slide 9: Object-Oriented & Systems Design (C++20)
- **Polymorphism & Strategy Pattern:** `IAiProvider` base class with `OpenAiCompatibleProvider`, `GeminiProvider`, and `AnthropicProvider` selected dynamically at runtime.
- **RAII Resource Management:** `SqliteDb` / `BrainDb` wrappers guarantee deterministic handle cleanup and thread-safe per-brain mutex locking (`mutex_for_brain`).
- **Modular Kotlin Architecture:** Shared `AuraSharedKit.kt` and `AuraNotebooksOcr.kt` provide uniform UI, streaming, offline OCR, and outbox sync across all 8 standalone Android apps.

---

## Slide 10: Live Demo Flow (End-to-End)
1. **Sign In Once:** Log into **AURA Core** → the other 7 apps auto-authenticate via **SSO**.
2. **Meeting Capture:** Join a Google Meet with the **AURA Meetings Extension** → end call → AI summarizes decisions & tasks into Brain → open **AURA Meetings** on phone, tap a speaker's name, and ask AURA about the meeting.
3. **Offline OCR & PPTX Notebook:** Open **Notebooks & Offline OCR** → create a Notebook → scan an image offline + import a `.pptx` → tap **Generate Flashcards & Quiz → AURA Study**.
4. **Proactive Pro Hub:** Open **AURA Pro Hub** → stream a query with `web_search` or personal data → inspect the **SQLite Audit Trail** → tap **Briefing** for your 30-second daily digest.

---

## Slide 11: Conclusion & Future Roadmap
- **What We Built:** A complete, production-ready, multi-server C++20 + Android + Browser Extension Personal AI Operating System.
- **Next Steps:**
  - Vector embeddings (`sqlite-vec`) for semantic retrieval over 10,000+ memories.
  - End-to-end encrypted cloud sync for `brain.db` backups.
  - Wear OS companion for quick voice capture & health alerts.

**Thank You — Questions & Live Demo!**
