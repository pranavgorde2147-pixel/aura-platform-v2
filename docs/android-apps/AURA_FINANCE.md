# AURA Finance (`aura_finance`) — Android Studio Blueprint

## 1. Why This App Is Needed
Expenses, monthly budgets, and PDF receipts/invoices are usually scattered across UPI apps, emails, and gallery folders. **AURA Finance** unifies them inside your private Brain Vault so you can track spending, store receipts by category, and ask natural-language questions like *"How much did I spend on travel this month?"* or *"Move this invoice to Finance"*.

---

## 2. Interactive UI & Navigation Design (Jetpack Compose + Material 3)
1. **Spending & Budget Overview Tab**:
   - Monthly total spent vs. budget progress bar (computed locally in Kotlin from `aura_finance` records).
   - Category breakdown chips (`Food`, `Travel`, `Education`, `Bills`) + recent transactions `LazyColumn`.
2. **Quick Add Expense / Budget FAB**:
   - Amount, Title, Category, Date (`YYYY-MM-DD`), Type (`expense` / `budget`) → **Save**.
   - Optional **Attach Receipt Photo / PDF** toggle.
3. **Receipts & Statements Vault Tab**:
   - Camera/PDF scanner uploading to Vault category `Finance`.
   - Document cards with Download, Rename, Move Category, and Delete.
4. **AI Spending Insights Bar**:
   - Ask AURA: *"Summarize my expenses this month"* or *"Compare my spending with my budget"*.

---

## 3. Server Connection & Auth
- **Headers**: `Authorization: Bearer <JWT>`, `X-Aura-Client-App: aura_finance`
- **Startup**: `GET /api/apps/aura_finance/dashboard`

---

## 4. Fetching Data & Reducing Server Load
- **Client-Side Aggregation**: Fetch `aura_finance` records once via `/api/apps/aura_finance/dashboard` and compute totals, category sums, and charts locally in Kotlin—zero extra aggregation queries needed on Server 1/3.
- **Compress Receipt Photos**: Compress camera JPEGs (e.g., max `1280px`, `80%` quality) before uploading to `POST /api/vault/documents` to save bandwidth and Brain storage quota.

---

## 5. Sending Data to Server
- **Log Expense / Budget (`POST /api/apps/records`)**:
  ```json
  {
    "app_id": "aura_finance",
    "record_type": "expense",
    "title": "DBMS Textbook & Stationery",
    "category": "Finance",
    "summary": "Spent 650 INR on DBMS Textbook",
    "payload": {
      "amount": 650,
      "currency": "INR",
      "tx_type": "expense",
      "spend_category": "Education",
      "due_date": "2026-12-01",
      "status": "logged"
    }
  }
  ```
- **Upload Receipt (`POST /api/vault/documents`)**: Multipart upload with `category="Finance"`, `media_type="images"` (or `"documents"`).
- **AI Finance Insights (`POST /api/brain/chat`)**: `{ source_app: "aura_finance", message: "..." }`.

---

## 6. Complete Feature List
- Structured expense & budget tracking in `brain.db`
- Local Kotlin spending charts & budget progress bars
- Compressed receipt & bank statement Vault (`category: "Finance"`)
- Natural-language spending insights & document organization via AI
