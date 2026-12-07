# Moa Backend (Ktor)

Moa's own server. It sits between the Android app and the MOA Bank mock server:

```
Android app  ──►  Moa backend (this repo)  ──►  MOA Bank mock server (Hani)
                        │
                        ▼
                Firestore (same Firebase project)
```

It does these jobs:
0. **Accounts**: sign up, login and forgot password (through Firebase Auth).
1. **Connect bank + sync**: the user connects one or more bank accounts / cards (one bank login each), and we import their new payments (on connect, on pull-to-refresh, and every 60 s in the background).
2. **Categorization engine**: puts each payment into a pocket (user rule → keyword → "Others"), and learns when the user moves a payment.
3. **Budget alerts**: sends a push notification (FCM) once at 80% and once at 100% of a pocket's monthly budget.
4. **Exchange rates**: what 1 KRW is worth in another currency (for sending money home), and each official source's
   own rate (central banks, the ECB, ...). All real data, from Frankfurter.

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

Set them in your shell / IDE run configuration, or copy `.env.example` to `.env` in this folder and fill it in
(one `NAME=value` per line). `.env` is in `.gitignore`. A real environment variable wins over `.env`.

| Name | What | Default |
|---|---|---|
| `PORT` | Server port | `8080` |
| `BANK_BASE_URL` | Bank mock server | `https://moa-bank-server.onrender.com` |
| `SYNC_INTERVAL_SECONDS` | Background sync interval | `60` |
| `FIREBASE_SERVICE_ACCOUNT` | Whole key JSON as text (use this on Render instead of the file) | (none) |
| `FIREBASE_WEB_API_KEY` | Firebase console → ⚙️ Project settings → General → **Web API Key** (it only shows up after Authentication is turned on). Needed for `/auth/signup`, `/auth/login`, `/auth/refresh` | (none: those return 500) |

### Firebase console setup for accounts
- **Build → Authentication → Get started**, then **Sign-in method** → enable **Email/Password**.
- Emails don't have to be real (e.g. `minji@moa.test`). Firebase never sends any email: "forgot password" is a mock (see below).

---

## API contract (for the Android team)

Every endpoint except `/health` and `/auth/*` (but `/auth/logout` does) needs the **Firebase Auth ID token** of the logged-in user
(the `idToken` from `/auth/login` or `/auth/signup`):

```
Authorization: Bearer <idToken>
```

Errors always look like `{"error": "message"}`. 401 = not logged in / token expired.

| Method | Path | Body | Response | Used by screen |
|---|---|---|---|---|
| GET | `/health` | none | `{"status":"ok"}` | (wake-up check) |
| POST | `/auth/signup` | `{"name":"Minji","email":"minji@example.com","password":"secret123"}` | `AuthResponse` (201) | Sign up |
| POST | `/auth/login` | `{"email":"minji@example.com","password":"secret123"}` | `AuthResponse` | Login |
| POST | `/auth/forgot-password` | `{"email":"minji@example.com"}` | 204 (code goes to the server log) | Login → "Forgot password?" |
| POST | `/auth/reset-password` | `{"email":"minji@example.com","code":"482913","newPassword":"newpass123"}` | 204 | Forgot password → enter code + new password |
| POST | `/auth/refresh` | `{"refreshToken":"..."}` | `{"idToken","refreshToken","expiresIn"}` | (background, when the idToken expires) |
| POST | `/auth/logout` | `{"fcmToken":"..."}` (this phone's FCM token) | 204 | Profile / settings → Log out |
| GET | `/me` | none | `User` | (just name + email) |
| GET | `/me/profile` | none | `Profile` | Profile page |
| POST | `/me/fcm-token` | `{"token":"..."}` | 204 | After login: save phone's FCM token |
| GET | `/banks` | none | `[Bank]` | Connect Bank: bank picker |
| POST | `/bank/connect` | `{"bankCode":"004","username":"minji.demo","password":"demo1234"}` | `{"connected":true,"account":BankAccount,"newTransactions":3}` | Connect Bank (once per account/card) |
| GET | `/bank/accounts` | none | `[BankAccount]` | Connected accounts list |
| DELETE | `/bank/accounts/{id}` | none | 204 (404 if not connected) | Disconnect an account / card |
| POST | `/sync` | none | `{"newTransactions":1}` | Pull-to-refresh |
| GET | `/pockets` | none | `[Pocket]` | Home / pocket list |
| POST | `/pockets` | `{"name":"Travel","budget":200000,"category":"others"}` | `Pocket` (201) | Add pocket |
| PATCH | `/pockets/{id}` | `{"name":"Food","budget":300000}` (either field) | `Pocket` | Edit pocket / set budget |
| GET | `/transactions?pocketId=food` | none (`pocketId` optional) | `[Transaction]` newest first | Pocket Detail |
| PATCH | `/transactions/{id}` | `{"pocketId":"fun"}` | 204 | Move payment to another pocket |
| GET | `/summary` or `/summary?month=2026-10` | none | `MonthlySummary` | Homepage monthly recap |
| GET | `/currencies` | none | `[Currency]` | Exchange: currency picker |
| GET | `/rates/{currency}`, e.g. `/rates/IDR` | none | `ExchangeRate` (404 if no rate for that currency) | Exchange: 1 KRW in that currency + each source's rate |
| GET | `/rates/providers` | none | `[RateProvider]` | Exchange: rate source code → name |

**AuthResponse** (sign up and login)
```json
{ "user": { "uid": "aBcD1234uid", "name": "Minji", "email": "minji@example.com" },
  "idToken": "eyJhbGciOiJSUzI1NiIs...", "refreshToken": "AMf-vBx...", "expiresIn": 3600 }
```
**User** (`GET /me`) is the same as `user` above.

**Profile** (`GET /me/profile`, everything the profile page needs in one call)
```json
{ "user": { "uid": "aBcD1234uid", "name": "Minji", "email": "minji@example.com" },
  "summary": { "pockets": 6, "transactions": 42, "bankAccounts": 2 },
  "bankAccounts": [ BankAccount, BankAccount ] }
```
- `summary.pockets` = what `GET /pockets` returns, `summary.transactions` = all imported payments (also from disconnected accounts),
  `summary.bankAccounts` = connected accounts/cards.
- `bankAccounts` is the same list as `GET /bank/accounts`: show each as `bankName` + `accountNumber` (or `last4`).

How the app should use the tokens:
1. After sign up or login, save `idToken` and `refreshToken` on the phone (e.g. EncryptedSharedPreferences). Then call `POST /me/fcm-token`.
2. Send `idToken` on every request. It expires after `expiresIn` seconds (1 hour).
3. On a 401, call `POST /auth/refresh` with the `refreshToken`, save both new tokens, and retry the request once.
4. If `/auth/refresh` also gives 401, go to the login screen.
5. **Log out**: call `POST /auth/logout` with the phone's FCM token (so this phone stops getting that user's budget alerts),
   then delete the saved tokens and go to the login screen. Delete them even if the call fails (no internet, 401).
   This only logs out this phone. (Resetting the password logs out all phones.)

Auth errors the app should show:

| Status | `error` | When |
|---|---|---|
| 400 | `Name is required` / `Enter a valid email` / `Password must be at least 6 characters` / `Email and password are required` / `Code is required` | Bad input |
| 400 | `Wrong or expired code` | `/auth/reset-password` with a bad code |
| 401 | `Wrong email or password` | Login failed |
| 401 | `Session expired. Please log in again` | `/auth/refresh` failed |
| 403 | `This account has been disabled` | Disabled in the Firebase console |
| 409 | `This email is already registered` | Sign up with a used email |
| 429 | `Too many attempts. Please try again later` | Firebase blocked it for a while |

**Forgot password (mock, no real email)**:
1. `POST /auth/forgot-password` always gives 204, even if no account uses that email (so nobody can use it to check who has an account).
   If the account exists, the backend prints the code in its console instead of emailing it:
   `Password reset code for minji@example.com: 482913 (valid 10 min)`.
   The app shows "Enter the code we sent you" (for the demo, read it from the server console).
2. `POST /auth/reset-password` with the code and the new password. Then the user logs in with the new password.

A code works once, for 10 minutes, and stops working after 5 wrong tries. Codes are kept in memory, so restarting the server clears them.

**Bank** (`GET /banks`, the bank server's list: code → name)
```json
{ "code": "088", "name": "신한은행", "nameEn": "Shinhan Bank" }
```

**BankAccount** (one connected account or card)
```json
{ "id": "acc_001", "bankCode": "088", "bankName": "신한은행", "bankNameEn": "Shinhan Bank",
  "type": "bank_account", "name": "Shinhan Savings", "accountNumber": "110-123-456789",
  "last4": "6789", "needsReconnect": false }
```
- Show it as `bankName + " " + last4` → `신한은행 6789`. `type` is `bank_account` or `card` (card numbers are masked).
- `id` is the same as a Transaction's `accountId`, so the app can show which account a payment came from.

**Connecting accounts**: the bank gives one token per account, so the user connects each account or card separately:
pick a bank (`bankCode` from `GET /banks`), then that account's username and password at that bank.
Connecting the same account again just replaces its token.
If `needsReconnect` is `true`, the bank stopped accepting that account's token (e.g. the bank's demo data was reset):
show "Reconnect" and call `POST /bank/connect` again for it. Until then it isn't synced; the other accounts still are.

`GET /transactions` returns the payments of **all** connected accounts together (each has its `accountId`).

**Disconnecting** (`DELETE /bank/accounts/{id}`): we forget that account's bank token and stop syncing it.
Its payments that were already imported **stay** in `/transactions` and in the pocket totals.
Connecting it again later imports what was missed, without duplicates.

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

**ExchangeRate** (`GET /rates/IDR`). Money is always sent **from KRW**. All numbers are real (Frankfurter).
```json
{ "from": "KRW", "to": "IDR", "rate": 13.5591, "date": "2026-11-24",
  "providers": [ { "providerCode": "BDI", "rate": 13.552,  "date": "2026-11-23" },
                 { "providerCode": "BI",  "rate": 13.5528, "date": "2026-11-24" },
                 { "providerCode": "BNA", "rate": 13.5343, "date": "2026-11-23" } ] }
```
(`providers` is shortened here: IDR has about 30 sources.)
- `rate` is for **1 KRW**: 1 KRW = 13.5591 IDR, Frankfurter's blend of the sources' rates. The KRW field starts at 1,
  so show `rate` as is. When the user types another amount, the app converts it itself: `amount × rate`
  (no new request needed). The same works for each source's `rate`.
- `providers`: each official source's own rate for 1 KRW (central banks, the ECB, ...), sorted by code, with the day
  it was published. Show the source's name from `GET /rates/providers` for its `providerCode` (`BI` = Bank Indonesia).
  Sources Frankfurter flags as outliers are left out. The list can be empty (GGP, IMP, JEP: tied to the British pound).
- `date`: the day of the rate. Each source publishes on its own schedule, so a source's `date` can be a few days older.
- Rates have about 5 significant digits. Very small ones may arrive in E notation (USD `7.4372E-4`):
  still normal JSON numbers, so format them for display.
- `/rates/idr` works too. 404 `No exchange rate for XYZ` if the currency isn't in `GET /currencies`.
  503 `Exchange rates are not available right now. Try again later` if the rate source can't be reached
  (only before the first successful download; after that, the last rates are used).
- Rates come from [Frankfurter](https://frankfurter.dev) (free, no API key, open source). It collects official
  reference rates from central banks and similar sources, published once or a few times a day.
  The backend downloads them at most once an hour. These are reference rates, not what a bank or transfer app charges.

**Currency** (`GET /currencies`, sorted by code; real currencies only: no KRW itself, crypto or metals)
```json
{ "code": "IDR", "name": "Indonesian Rupiah" }
```

**RateProvider** (`GET /rates/providers`, rate source code → name, sorted by code; fetch once and keep it, like `/banks`)
```json
{ "code": "BI", "name": "Bank Indonesia" }
```

**Push notifications** (FCM):
- Every new payment: title `₩5,600 at 스타벅스 강남점`, body `Added to Food · ₩8,200 of ₩10,000 used this month`.
  Not sent for the first import when the bank is connected (so no flood of old payments).
  Can be turned off with `users/{uid}.settings.transactionAlerts = false` (Hani's settings API).
- Budget alert at 80% / 100%: title `Food: 80% used`, body `You've spent ₩245,000 of ₩300,000 this month.`

### Demo flow (for the presentation)
1. App: `POST /bank/connect` with bank `004` (KB국민은행), `minji.demo` / `demo1234`: that's Minji's KB card `acc_002`, which has payments.
   Default pockets are created and this month's payments are sorted. (Bank `088` with the same login connects her Shinhan account `acc_001`.)
2. App: `PATCH /pockets/food` with a small budget, e.g. `{"budget": 10000}`.
3. Postman: `POST https://moa-bank-server.onrender.com/demo/transaction` with `{"account_id":"acc_002"}` to make a new card payment.
4. Within 60 s (or right away with `POST /sync`) the payment lands in a pocket, and a push alert arrives if the budget passes 80% / 100%.

---

## Firestore structure

```
users/{uid}
    fcmToken, bankConnected
users/{uid}/bankAccounts/{bankAccountId}         ← bank's account ID; one bank token per account; deleted on disconnect
    bankCode, bankName, bankNameEn, accountType, accountName, accountNumber, holderName,
    accessToken, expiresAt, needsReconnect, connectedAt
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
| `auth/AuthClient.kt` | Sign up / login / forgot password / token refresh through Firebase Auth |
| `auth/ResetCodes.kt` | Mock forgot-password codes (in memory) |
| `bank/BankClient.kt` | Calls the MOA Bank mock server |
| `engine/Categorizer.kt` | **Engine part 1**: which pocket? (keywords + user rules) |
| `engine/BudgetChecker.kt` | **Engine part 3**: 80% / 100% alert logic |
| `engine/MonthlySummary.kt` | Monthly recap numbers for the Homepage |
| `engine/TransactionNotice.kt` | Text of the "new payment" push |
| `engine/PocketEngine.kt` | Runs the engine for new payments and corrections, sends FCM |
| `engine/SyncService.kt` | Gets new payments from the bank |
| `data/MoaRepository.kt` | All Firestore reads/writes |
| `rates/Rates.kt` | Exchange rate data: Frankfurter's JSON → our rate table (no crypto/metals, no outliers) |
| `rates/RateClient.kt` | Downloads exchange rates from Frankfurter and keeps them for 1 hour |
| `src/test/.../EngineTest.kt` | Unit tests for the engine |
| `src/test/.../AuthTest.kt` | Unit tests for auth error messages and the email check |
| `src/test/.../ResetCodesTest.kt` | Unit tests for the forgot-password codes |
| `src/test/.../RatesTest.kt` | Unit tests for the exchange rates (Frankfurter data, download/keep) |

## Deploy to Render (later)
New → Web Service → connect this repo → Render detects the `Dockerfile`.
Add env var `FIREBASE_SERVICE_ACCOUNT` = the full contents of `serviceAccountKey.json`, and `FIREBASE_WEB_API_KEY`.

## Notes / TODO
- The bank access tokens are stored in Firestore for the demo. A real app would encrypt them.
- Users who connected a bank before the bank server changed (old `bank` field on `users/{uid}`) must connect again.
- Keyword lists in `Categorizer.kt` are a starting point. Add merchants you see in testing.
- Exchange rates are official reference rates (Frankfurter), not what a bank or transfer app charges.
  Transfer apps (Wise, SentBe, WireBarley, Western Union, ...) have no public API for transfers from KRW,
  so their fees and rates aren't shown. Add them if we get official (partner) API access.
- Firestore security rules: the app should **read** pockets/transactions only through this API (or rules that allow `users/{uid}` only for that uid).
---

## Team

| Name | GitHub | Role |
|:---:|:---:|:---:|
| Aliya Rizqiningrum Salamun | [@aliyars](https://github.com/aliyars) | Frontend |
| Najwa Kahani Fatima | [@najwakahanifatima](https://github.com/najwakahanifatima) | Backend |
| Heleni Gratia Tampubolon | [@mineraleee](https://github.com/mineraleee) | Frontend |
| Aye Thadar Soe (에이데다소이) | [@ava-builds](https://github.com/ava-builds) | Backend |

Thank you ~
