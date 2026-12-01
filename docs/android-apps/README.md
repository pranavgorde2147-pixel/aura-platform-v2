# AURA Android Studio Integration Guide (Shared SDK & Architecture)

> **Core Philosophy:** *"Apps are doors. The Personal Brain is the destination."*  
> All **8 AURA Android apps** connect exclusively to **Server 1** (`https://aura-server1a-core.onrender.com`, or `http://10.0.2.2:10000` in the Android Emulator). No app ever connects directly to Server 2, Server 3, or another app's local database.

---

## 1. Gradle Dependencies (`app/build.gradle.kts`)
```kotlin
dependencies {
    // Networking
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // Jetpack Compose + Material 3
    implementation(platform("androidx.compose:compose-bom:2024.10.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.navigation:navigation-compose:2.8.3")

    // Local Cache & Offline Outbox (Reduces Server Load)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
}
```

---

## 2. How to Connect Every App to AURA Server 1

### A. OkHttp Auth + App-Identity Interceptor
Every request MUST include both `Authorization: Bearer <JWT>` and `X-Aura-Client-App: <app_id>`:
```kotlin
class AuraAuthInterceptor(
    private val tokenProvider: () -> String?,
    private val appId: String
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val builder = chain.request().newBuilder()
            .addHeader("X-Aura-Client-App", appId)
            .addHeader("Accept", "application/json")
        tokenProvider()?.let { token ->
            builder.addHeader("Authorization", "Bearer $token")
        }
        return chain.proceed(builder.build())
    }
}
```

### B. Account Creation vs. Sign-In Rules
- **Account Creation (`POST /api/auth/register`) — AURA Core ONLY**:
  Only `aura_core` can register new accounts and provision a user's `brain.db`. Other apps receive `403 CORE_APP_REQUIRED` if they attempt registration.
- **Sign-In (`POST /api/auth/login`) — All 8 Apps**:
  All 7 companion apps show a Sign-In screen (plus a button *"New to AURA? Create account in AURA Core"*). On login success, save `data.token` in `EncryptedSharedPreferences`.
- **Auto-Bootstrap (`GET /api/apps/bootstrap`)**:
  Call once after login to fetch `user`, `brain` (`brain_id`, `ai_identity`), `ai_configured`, `applications`, and `endpoints`.

---

## 3. Server Load-Reduction & Performance Rules (Mandatory for All 8 Apps)
Because Server 1 runs on Render Free (512 MB RAM) and forwards Brain operations to your laptop over a tunnel:
1. **Single-Call Startup (`GET /api/apps/{app_id}/dashboard`)**:
   Fetch `permissions`, `records`, `notifications`, and `preferences` in **1 HTTP request** on launch instead of 4 separate calls.
2. **Local-First `Room` Cache + Pull-to-Refresh**:
   Render UI immediately from `Room` SQLite on Android, then refresh in the background on launch or user pull-to-refresh. Never poll in tight loops.
3. **Batch Before Sending (`POST /api/apps/ingest`)**:
   Buffer high-frequency events locally (e.g., 5-minute voice transcripts in Daily Diary, or step counts) and send a **single batch** on an hourly/daily schedule.
4. **Offline Outbox with `WorkManager`**:
   If the laptop tunnel or network is temporarily offline (`502`/`503`), queue writes in `Room` and let `WorkManager` (`NetworkType.CONNECTED`, exponential backoff) sync automatically later.
5. **Respect `limit` & Filters**:
   Use `?limit=25` or `?app_id=...` on list endpoints to keep payloads small.

---

## 4. Standard Response Envelope
- **Success (`2xx`)**: `{ "ok": true, "data": { ... } }`
- **Error (`4xx`/`5xx`)**: `{ "ok": false, "error": { "code": "...", "message": "..." } }`

---

## 5. Detailed App Blueprints
1. [AURA Core](AURA_CORE.md) (`aura_core`) — OS Hub, Brain Chat, Vault, Special Document Vault, AI Settings & Database Inspector
2. [AURA Daily Diary](AURA_DAILY_DIARY.md) (`aura_diary`) — 5-min voice-to-text, 1-hour AI summary & Calendar-wise hourly view
3. [AURA Health](AURA_HEALTH.md) (`aura_health`) — Personal Doctor, Gym, Water, Steps, Sleep, Medicine Alerts & Medical Reports
4. [AURA Study](AURA_STUDY.md) (`aura_study`) — AI Tutor with Cross-App Exam & Sleep Reminders
5. [AURA Notification Hub](AURA_NOTIFICATION_HUB.md) (`aura_notifications`) — Alerts, Tasks, Dynamic Calendar & Tomorrow/Next-Month AI Planner
6. [AURA Travel](AURA_TRAVEL.md) (`aura_travel`) — Preferences-Aware Itineraries & Tickets Vault
7. [AURA Meetings](AURA_MEETINGS.md) (`aura_meetings`) — Transcripts, Decisions, Action Items & Knowledge Graph Links
8. [AURA Finance](AURA_FINANCE.md) (`aura_finance`) — Expenses, Budgets, Receipts Vault & Spending Insights
