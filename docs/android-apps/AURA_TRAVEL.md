# AURA Travel (`aura_travel`) — Android Studio Blueprint

## 1. Why This App Is Needed
Every time you plan a trip in a normal travel app, you have to re-enter that you prefer window seats, love Japan, or dislike red-eye flights. **AURA Travel** reads your **Personal Brain preferences** and past trip memories automatically, plans personalized itineraries, and keeps all boarding passes, hotel confirmations, and visas organized in your private Travel Vault.

---

## 2. Interactive UI & Navigation Design (Jetpack Compose + Material 3)
1. **Travel Preferences & Upcoming Trips Tab**:
   - Top **My Travel Preferences** card (`favourite_destination`, `seat_preference`, `hotel_style`) with quick-edit chips.
   - **Upcoming Trips** `LazyColumn` showing destination, dates (`due_date`), and itinerary summary.
2. **AI Trip Planner Tab**:
   - Conversational planner pre-loaded with your Brain preferences (e.g. *"Plan a 5-day Japan trip with my seat & food preferences"*).
   - **"Save Itinerary to Calendar"** button → posts trip dates to `aura_calendar` & `aura_travel`.
3. **Travel Documents Vault Tab**:
   - Upload/view/download boarding passes, hotel bookings, and tickets stored in Vault category `Travel`.
   - *(Note: Sensitive passports/Aadhaar stored in `SpecialVault` remain strictly locked to AURA Core.)*

---

## 3. Server Connection & Auth
- **Headers**: `Authorization: Bearer <JWT>`, `X-Aura-Client-App: aura_travel`
- **Startup**: `GET /api/apps/aura_travel/dashboard` (fetches `records`, `notifications`, and `preferences` in 1 call!).

---

## 4. Fetching Data & Reducing Server Load
- **Use Dashboard Preferences**: `GET /api/apps/aura_travel/dashboard` already includes `preferences`—no extra `/api/brain/preferences` call needed on startup.
- **Cache Tickets Offline**: Once a boarding pass/PDF is downloaded via `GET /api/vault/documents/{id}/download`, cache it in app-private `filesDir` for offline airport access.

---

## 5. Sending Data to Server
- **Update Travel Preference (`POST /api/brain/preferences`)**:
  ```json
  {
    "preference_key": "seat_preference",
    "preference_value": "Window seat",
    "category": "Travel",
    "source_app": "aura_travel"
  }
  ```
- **Save Trip Itinerary (`POST /api/apps/records`)**: `app_id: "aura_travel"`, `record_type: "itinerary"`, `payload: { due_date, details, status: "scheduled" }`.
- **Upload Ticket (`POST /api/vault/documents`)**: Multipart upload with `category="Travel"`, `media_type="documents"` (or `"images"`).
- **AI Travel Chat (`POST /api/brain/chat`)**: `{ source_app: "aura_travel", message: "..." }`.

---

## 6. Complete Feature List
- Automatic reading & updating of `personal_preferences` in `brain.db`
- AI trip & itinerary planner personalized from Brain history
- Offline-cached boarding pass & booking Vault (`category: "Travel"`)
- Calendar & Notification Hub integration for flight/trip dates
