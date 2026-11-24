# Moa Backend (Ktor)

Moa's own server. It sits between the Android app and the MOA Bank mock server:

```
Android app  ──►  Moa backend (this repo)  ──►  MOA Bank mock server (Hani)
                        │
                        ▼
                Firestore (same Firebase project)
```

It does three jobs:
1. **Connect bank + sync**: logs in to the bank and imports new card payments (on connect, on pull-to-refresh, and every 60 s in the background).
2. **Categorization engine**: puts each payment into a pocket (user rule → keyword → "Others"), and learns when the user moves a payment.
3. **Budget alerts**: sends a push notification (FCM) once at 80% and once at 100% of a pocket's monthly budget.

---

## Run it on your Mac

1. **Get the Firebase key**: Firebase console → ⚙️ Project settings → **Service accounts** → **Generate new private key**.
   Save the file in this folder as `serviceAccountKey.json`. (It's in `.gitignore`, so **never** commit it.)
2. Run the unit tests (no Firebase needed):
   ```
   ./gradlew test
   ```
3. Start the server:
   ```
   ./gradlew run
   ```
4. Open http://localhost:8080/health → you should see `{"status":"ok"}`.

Needs JDK 17+ (Android Studio's built-in JDK works). In IntelliJ / Android Studio, just open this folder and press ▶ on `main` in `Application.kt`.

### Environment variables (all optional on your Mac)

| Name | What | Default |
|---|---|---|
| `PORT` | Server port | `8080` |
| `BANK_BASE_URL` | Bank mock server | `https://moa-bank-server.onrender.com` |
| `SYNC_INTERVAL_SECONDS` | Background sync interval | `60` |
| `FIREBASE_SERVICE_ACCOUNT` | Whole key JSON as text (use this on Render instead of the file) | (none) |

---

## API contract (for the Android team)

Every endpoint except `/health` needs the **Firebase Auth ID token** of the logged-in user:

```
Authorization: Bearer <FirebaseAuth.getInstance().currentUser.getIdToken()>
```

Errors always look like `{"error": "message"}`. 401 = not logged in / token expired.

| Method | Path | Body | Response | Used by screen |
|---|---|---|---|---|
| GET | `/health` | none | `{"status":"ok"}` | (wake-up check) |
| POST | `/me/fcm-token` | `{"token":"..."}` | 204 | After login: save phone's FCM token |
| POST | `/bank/connect` | `{"username":"minji.demo","password":"demo1234"}` | `{"connected":true,"newTransactions":4}` | Connect Bank |
| POST | `/sync` | none | `{"newTransactions":1}` | Pull-to-refresh |
| GET | `/pockets` | none | `[Pocket]` | Home / pocket list |
| POST | `/pockets` | `{"name":"Travel","budget":200000,"category":"others"}` | `Pocket` (201) | Add pocket |
| PATCH | `/pockets/{id}` | `{"name":"Food","budget":300000}` (either field) | `Pocket` | Edit pocket / set budget |
| GET | `/transactions?pocketId=food` | none (`pocketId` optional) | `[Transaction]` newest first | Pocket Detail |
| PATCH | `/transactions/{id}` | `{"pocketId":"fun"}` | 204 | Move payment to another pocket |
| GET | `/summary` or `/summary?month=2026-10` | none | `MonthlySummary` | Homepage monthly recap |

**Pocket**
```json
{ "id": "food", "name": "Food", "category": "food",
  "budget": 300000, "spent": 245000, "percentUsed": 81, "month": "2026-11" }
```

**Transaction**
```json
{ "id": "mb_90001", "accountId": "acc_002", "merchantName": "스타벅스 강남점",
  "amount": 5600, "type": "debit", "approvedAt": "2026-11-13T11:42:50.202+09:00",
  "pocketId": "food", "assignedBy": "KEYWORD" }
```
`assignedBy`: `KEYWORD` (auto), `USER_RULE` (auto, learned from the user), `FALLBACK` (went to Others), `USER` (user moved it).

**MonthlySummary**
```json
{ "month": "2026-11", "totalSpent": 245000, "totalBudget": 600000, "percentOfBudget": 40,
  "transactionCount": 23, "previousMonthTotal": 310000, "changeFromPreviousMonth": -65000,
  "topMerchant": "쿠팡(주)",
  "pockets": [ { "pocketId": "food", "name": "Food", "spent": 120000, "budget": 300000,
                 "percentOfBudget": 40, "percentOfTotal": 48 } ] }
```
`pockets` is sorted biggest spending first. `percentOfTotal` is ready for a pie/donut chart.

**Push notifications** (FCM):
- Every new payment: title `₩5,600 at 스타벅스 강남점`, body `Added to Food · ₩8,200 of ₩10,000 used this month`.
  Not sent for the first import when the bank is connected (so no flood of old payments).
  Can be turned off with `users/{uid}.settings.transactionAlerts = false` (Hani's settings API).
- Budget alert at 80% / 100%: title `Food: 80% used`, body `You've spent ₩245,000 of ₩300,000 this month.`

### Demo flow (for the presentation)
1. App: `POST /bank/connect` with `minji.demo` / `demo1234`. Default pockets are created and this month's payments are sorted.
2. App: `PATCH /pockets/food` with a small budget, e.g. `{"budget": 10000}`.
3. Postman: `POST https://moa-bank-server.onrender.com/demo/transaction` with `{"account_id":"acc_002"}` to make a new card payment.
4. Within 60 s (or right away with `POST /sync`) the payment lands in a pocket, and a push alert arrives if the budget passes 80% / 100%.

---

## Firestore structure

```
users/{uid}
    fcmToken, bankConnected, bank { accessToken, expiresAt }, settings { transactionAlerts }
users/{uid}/pockets/{pocketId}
    name, category, budget, spent, month, alert80Sent, alert100Sent
users/{uid}/transactions/{bankTransactionId}      ← bank's ID, so the same payment is never saved twice
    accountId, merchantName, amount, type, status, approvedAt, month, pocketId, assignedBy, counted
users/{uid}/merchantRules/{merchantKey}           ← learned from user corrections ("스타벅스" → fun)
    pocketId
```

Default pockets (created on first use, budget 0 = not set): `food`, `transport`, `shopping`, `fun`, `others`.
`spent` counts **this month only** and resets automatically when the month changes.

---

## Code map

| File | What it does |
|---|---|
| `Application.kt` | Starts the server, Firebase login check, background sync job |
| `routes/Routes.kt` | All API endpoints + request/response shapes |
| `bank/BankClient.kt` | Calls the MOA Bank mock server |
| `engine/Categorizer.kt` | **Engine part 1**: which pocket? (keywords + user rules) |
| `engine/BudgetChecker.kt` | **Engine part 3**: 80% / 100% alert logic |
| `engine/MonthlySummary.kt` | Monthly recap numbers for the Homepage |
| `engine/TransactionNotice.kt` | Text of the "new payment" push |
| `engine/PocketEngine.kt` | Runs the engine for new payments and corrections, sends FCM |
| `engine/SyncService.kt` | Gets new payments from the bank |
| `data/MoaRepository.kt` | All Firestore reads/writes |
| `src/test/.../EngineTest.kt` | Unit tests for the engine |

## Deploy to Render (later)
New → Web Service → connect this repo → Render detects the `Dockerfile`.
Add env var `FIREBASE_SERVICE_ACCOUNT` = the full contents of `serviceAccountKey.json`.

## Notes / TODO
- The bank access token is stored in Firestore for the demo. A real app would encrypt it.
- Keyword lists in `Categorizer.kt` are a starting point. Add merchants you see in testing.
- Firestore security rules: the app should **read** pockets/transactions only through this API (or rules that allow `users/{uid}` only for that uid).
