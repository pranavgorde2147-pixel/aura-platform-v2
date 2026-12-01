# AURA Core (`aura_core`) — Android Studio Blueprint

## 1. Why This App Is Needed
Users should never manage 8 separate accounts, 8 separate AI keys, or scattered sensitive documents. **AURA Core** is the master control center of the ecosystem:
- It is the **only** app allowed to create new user accounts and provision isolated Personal Brains (`brain.db`).
- It gives the user **full visibility and control** over all memories, preferences, files, and app permissions across every connected AURA app.
- It houses the **Special Document Vault (`SpecialVault`)** for sensitive IDs and legal records (Aadhaar card, PAN, Passport, Land Deeds) that no other app can access.
- It includes the **Database Inspector** for live SQL transparency and academic DBMS demonstration.

---

## 2. Interactive UI & Navigation Design (Jetpack Compose + Material 3)
Use a dark glassmorphic theme (`#0B0F17` background, `#5B8CFF` primary accent, `#3DD9B6` secondary) with a **Bottom Navigation Bar** + **Navigation Drawer**:

1. **Auth & Provisioning Screen**:
   - Tabs: **Sign In** | **Create Brain**.
   - On **Create Brain**: Full Name, Email, Password, optional Admin toggle. Shows animated Brain provisioning progress (`Provisioning isolated SQLite brain.db...`) and displays the generated `brain_id` & `ai_identity` on success.
2. **Home Tab**:
   - Animated glowing AURA Orb + personal greeting + quick-ask bar.
   - 2×2 Stat Grid (`Memories`, `Preferences`, `Documents`, `brain.db Size`).
   - Horizontal **Connected Apps Launcher** + **Recent Brain Timeline** `LazyColumn`.
3. **Brain Chat & Memory Explorer Tab**:
   - **Chat Mode**: Streaming-style bubbles with tool-execution chips (e.g. `set_preference ✓ verified`).
   - **Destructive Confirmation Dialog**: Whenever `pending_confirmation.confirmation_token` is returned, pop up a red-accented `AlertDialog` showing the exact record to be deleted with **Confirm Delete** / **Cancel** buttons.
   - **Explorer Mode**: Search bar + filter chips (`All`, `Short-term`, `Long-term`, `Episodic`, `Semantic`, `Structured`) + Floating Action Button (`+`) to add/edit/delete memories and preferences.
4. **Vault & Special Document Vault Tab**:
   - **Special Document Vault Banner (Locked/Shield Icon)**: Photo picker (Camera/Gallery/PDF) + `Document Label` (e.g., `"Aadhaar Card"`) + `Key Info / Number` + **Save to Special Vault** button.
   - **General Vault**: Category filter chips, upload button, file cards with Download / Move Category / Rename / Delete, **Version History** bottom sheet with 1-click **Restore**, plus **Export JSON** and **SQLite Backup** actions.
5. **Settings & Inspector Drawer**:
   - **AI Provider Settings**: Dropdown (`Groq`, `OpenAI`, `Gemini`, `Anthropic`), Model input, masked encrypted key status (`Encrypted API key stored`), Save button.
   - **App Permissions**: List of all 8 apps with `Read` / `Write` / `Delete` Material `Switch` controls.
   - **Database Inspector**: Table list (`14` tables with PK/FK badges and row counts), live row data table, and **AI SQL Activity Feed** showing real executed SQL statements.
   - **Account & Security**: Explicit Brain Deletion dialog requiring the user to type `DELETE MY BRAIN`.

---

## 3. Server Connection & API Contract
- **Header**: `X-Aura-Client-App: aura_core`
- **Auth**: `POST /api/auth/register` (`client_app: "aura_core"`), `POST /api/auth/login`, `GET /api/auth/me`, `DELETE /api/account/brain`
- **Bootstrap**: `GET /api/apps/bootstrap`

---

## 4. Fetching Data & Reducing Server Load
- **On Launch**: Call `GET /api/brain/summary` and `GET /api/brain/timeline?limit=15` in parallel; cache in `Room`.
- **Memory Search**: Debounce search input by **400 ms** before calling `GET /api/brain/memories?q=...&limit=50`.
- **Inspector**: Only fetch `GET /api/inspector/my-brain/tables/{table}?limit=50` when the user taps a specific table.

---

## 5. Sending Data to Server
- **Chat**: `POST /api/brain/chat` with `{ message, conversation_id, source_app: "aura_core", local_time: "HH:mm" }`.
- **Confirm Delete**: `POST /api/brain/chat/confirm` with `{ confirmation_token }`.
- **Special Document Upload**: `POST /api/vault/special-documents` (multipart `file`, `doc_label`, `doc_details`).
- **AI Key Update**: `PUT /api/settings/ai-provider` with `{ provider, model, base_url, api_key }` (encrypted at rest via AES-256-GCM on Server 1).
- **App Permissions**: `PUT /api/apps/{app_id}/permissions` with `{ can_read, can_write, can_delete }`.

---

## 6. Complete Feature List
- Exclusive account registration & transactional `brain.db` provisioning
- Natural-language Brain Chat with verified SQLite tool execution & confirmation gate
- Special Document Vault (`SpecialVault`) for Aadhaar/PAN/Land Docs (Core-exclusive AI Q&A)
- Full Vault file manager, version history restore, JSON export/import & SQLite online backup
- Encrypted external AI provider configuration (Groq, OpenAI, Gemini, Anthropic)
- Per-app Read/Write/Delete permission manager & Database Inspector
