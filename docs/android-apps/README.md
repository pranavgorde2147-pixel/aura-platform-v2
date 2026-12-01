# AURA Android Studio Integration Guide (Shared SDK Contract)

All **8 AURA Android apps** connect to **Server 1** (`https://aura-server1a-core.onrender.com` or `http://10.0.2.2:10000` in the Android Emulator).

> **Philosophy:** Apps are doors. The Personal Brain is the destination. Every Android app uses the same user JWT token and communicates through Server 1—never directly with Server 2, Server 3, or another app's local database.

## 1. Gradle Dependencies (`app/build.gradle.kts`)
```kotlin
implementation("com.squareup.retrofit2:retrofit:2.11.0")
implementation("com.squareup.retrofit2:converter-gson:2.11.0")
implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
implementation("androidx.security:security-crypto:1.1.0-alpha06")
implementation("androidx.work:work-runtime-ktx:2.9.1")
```

## 2. Shared Authentication & Auto-Bootstrap Flow
1. **Login / Register** (`POST /api/auth/login` or `POST /api/auth/register`):
   Store `data.token` (JWT) in `EncryptedSharedPreferences`.
2. **Attach Bearer Header** on every request via an OkHttp `Interceptor`:
   ```kotlin
   requestBuilder.addHeader("Authorization", "Bearer $jwtToken")
   ```
3. **Auto-Bootstrap on App Launch** (`GET /api/apps/bootstrap`):
   Returns `user`, `brain` (`brain_id`, `ai_identity`), `ai_configured`, all registered `applications`, and all `endpoints`.
4. **One-Call App Dashboard** (`GET /api/apps/{app_id}/dashboard`):
   Returns `{ permissions, records, notifications, preferences }` for the app in a single HTTP request.

## 3. Standard Response Envelope
- **Success**: `{ "ok": true, "data": { ... } }`
- **Error**: `{ "ok": false, "error": { "code": "...", "message": "..." } }`

## 4. Your 8 AURA Android Apps
1. [AURA Core](AURA_CORE.md) — Main Brain OS, Chat, Vault, AI Settings & Database Inspector
2. [AURA Daily Diary](AURA_DAILY_DIARY.md) — 5-min voice-to-text, 1-hour AI summary & Calendar-wise hourly view
3. [AURA Health](AURA_HEALTH.md) — Gym, water, steps, sleep, medical reports, medicine alerts & Personal Doctor
4. [AURA Study](AURA_STUDY.md) — AI tutor with cross-app exam & sleep reminders
5. [AURA Notification Hub](AURA_NOTIFICATION_HUB.md) — Alerts, Tasks, Dynamic Calendar & Tomorrow/Next-Month AI Planner
6. [AURA Travel](AURA_TRAVEL.md) — Travel preferences, itineraries & tickets vault
7. [AURA Meetings](AURA_MEETINGS.md) — Transcripts, decisions, action items & memory links
8. [AURA Finance](AURA_FINANCE.md) — Expenses, budgets, receipts vault & spending insights
