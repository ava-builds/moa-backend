# MOA Bank Server Mock API Documentation

[POSTMAN API Collection](MOA-Bank-API.postman_collection.json)

## Overview

The MOA Bank API is a demo banking API for the MOA budget app. The app connects a customer's bank accounts and cards **one at a time**: for each one, the customer picks the bank and logs in with that account's username and password. Each login returns an access token for that one account. With it, the app reads the account and its transaction history. Demo endpoints simulate card payments and open new test accounts.

## Base URL

```
https://moa-bank-server.onrender.com
```

## Authentication

The API uses Bearer Token authentication for protected endpoints.

First, obtain an access token through the [login endpoint](#2-log-in-and-get-access-token). Then include the token in subsequent requests:

```
Authorization: Bearer <access_token>
```

**One login, one account, one token.** A token only gives access to the account it was issued for. To connect another account, log in again with that account's bank, username and password. The app keeps one token per connected account.

These return `401`:

| Error           | When                                                                        |
| --------------- | --------------------------------------------------------------------------- |
| `unauthorized`  | The `Authorization` header is missing                                       |
| `invalid_token` | The token is unknown, revoked or expired, or its account no longer exists   |

Tokens last 90 days. If the demo data is reseeded, accounts that aren't part of the seed are deleted and their tokens return `invalid_token`. Log in again when that happens.

## Test Data

| Bank code         | Username     | Password   | Connects                                                         | Ready-made token |
| ----------------- | ------------ | ---------- | ---------------------------------------------------------------- | ---------------- |
| `088` (신한은행)   | `minji.demo` | `demo1234` | `acc_001`: Shinhan Savings, bank account, `110-123-456789`       | `tok_demo_51c8`  |
| `004` (KB국민은행) | `minji.demo` | `demo1234` | `acc_002`: KB Check Card, card, `4518-****-****-5678`, with transactions | `tok_demo_7f3a`  |

Both accounts belong to Kim Minji. The username and password are the same at both banks, so the bank code decides which account a login connects. The ready-made tokens are valid until 2026-12-31 and let you call the API without logging in.

To get your own test accounts, use [Open New Account or Card](#6-open-new-account-or-card).

## Endpoints

### 1. List Banks

Returns the banks the app can connect to, ordered by bank code. Use it for the bank picker on the connect screen, and to show a connected account's bank name from its `bank_code`. No token is needed.

#### Endpoint

```
GET /banks
```

#### Full URL

```
https://moa-bank-server.onrender.com/banks
```

#### Example Request

```bash
curl https://moa-bank-server.onrender.com/banks
```

#### Response

```json
{
    "data": [
        { "bank_code": "002", "bank_name": "KDB산업은행", "bank_name_en": "KDB Korea Development Bank" },
        { "bank_code": "003", "bank_name": "IBK기업은행", "bank_name_en": "IBK Industrial Bank of Korea" },
        { "bank_code": "004", "bank_name": "KB국민은행", "bank_name_en": "KB Kookmin Bank" }
    ]
}
```

The codes are the 3-digit Korean financial institution codes (금융기관 코드). They're strings, so keep the leading zeros. The list rarely changes: fetch it once and cache it in the app. The full list:

| Bank code | Bank name    | Bank name (English)          |
| --------- | ------------ | ---------------------------- |
| `002`     | KDB산업은행  | KDB Korea Development Bank   |
| `003`     | IBK기업은행  | IBK Industrial Bank of Korea |
| `004`     | KB국민은행   | KB Kookmin Bank              |
| `007`     | Sh수협은행   | Sh Suhyup Bank               |
| `011`     | NH농협은행   | NH NongHyup Bank             |
| `020`     | 우리은행     | Woori Bank                   |
| `023`     | SC제일은행   | SC First Bank                |
| `027`     | 한국씨티은행 | Citibank Korea               |
| `031`     | iM뱅크       | iM Bank                      |
| `032`     | 부산은행     | Busan Bank                   |
| `034`     | 광주은행     | Kwangju Bank                 |
| `035`     | 제주은행     | Jeju Bank                    |
| `037`     | 전북은행     | Jeonbuk Bank                 |
| `039`     | 경남은행     | Kyongnam Bank                |
| `045`     | 새마을금고   | MG Saemaul Geumgo            |
| `048`     | 신협         | Shinhyup                     |
| `071`     | 우체국       | Korea Post                   |
| `081`     | 하나은행     | Hana Bank                    |
| `088`     | 신한은행     | Shinhan Bank                 |
| `089`     | 케이뱅크     | K Bank                       |
| `090`     | 카카오뱅크   | KakaoBank                    |
| `092`     | 토스뱅크     | Toss Bank                    |

### 2. Log In and Get Access Token

Logs the customer in to one account at the chosen bank and returns an access token for that account only. Call it again for each account the customer wants to connect.

#### Endpoint

```
POST /oauth/token
```

#### Full URL

```
https://moa-bank-server.onrender.com/oauth/token
```

#### Request Body

Send the request as `application/x-www-form-urlencoded` (JSON also works).

| Parameter    | Type   | Description                                                       | Example      |
| ------------ | ------ | ----------------------------------------------------------------- | ------------ |
| `grant_type` | String | OAuth grant type                                                  | `password`   |
| `bank_code`  | String | The account's bank, from [List Banks](#1-list-banks)              | `088`        |
| `username`   | String | The account's username at that bank                               | `minji.demo` |
| `password`   | String | The account's password                                            | `demo1234`   |
| `client_id`  | String | Client application identifier                                     | `budget-app` |

Other logins are listed under [Test Data](#test-data).

#### Example Request

```bash
curl -X POST https://moa-bank-server.onrender.com/oauth/token \
  -d "grant_type=password" \
  -d "bank_code=088" \
  -d "username=minji.demo" \
  -d "password=demo1234" \
  -d "client_id=budget-app"
```

#### Response

The response includes an access token. Save this token, together with the account it connects, and use it as a Bearer token for the protected endpoints.

```json
{
    "access_token": "tok_0a17f8f9accd4765deb86d28e49bcb9f",
    "token_type": "Bearer",
    "expires_in": 7776000,
    "scope": "accounts transactions"
}
```

`expires_in` is in seconds (90 days).

#### Errors

Errors on this endpoint follow the OAuth format, `{ "error": "...", "error_description": "..." }`, and return `400`:

| Error                    | When                                                                  |
| ------------------------ | --------------------------------------------------------------------- |
| `unsupported_grant_type` | `grant_type` isn't `password`                                         |
| `invalid_request`        | A parameter is missing                                                |
| `invalid_grant`          | There's no account with that username at that bank, or the password is wrong |

### 3. Get Connected Account

Returns the account the token was issued for, as a list with one item.

#### Endpoint

```
GET /accounts
```

#### Full URL

```
https://moa-bank-server.onrender.com/accounts
```

#### Headers

| Header          | Value                   |
| --------------- | ----------------------- |
| `Authorization` | `Bearer <access_token>` |

#### Example Request

```bash
curl https://moa-bank-server.onrender.com/accounts \
  -H "Authorization: Bearer tok_demo_51c8"
```

#### Response

```json
{
    "data": [
        {
            "account_id": "acc_001",
            "bank_code": "088",
            "account_type": "bank_account",
            "account_name": "Shinhan Savings",
            "account_number": "110-123-456789",
            "holder_name": "Kim Minji",
            "balance": 1250000
        }
    ]
}
```

| Field            | Type           | Description                                                                 |
| ---------------- | -------------- | --------------------------------------------------------------------------- |
| `account_id`     | String         | Use it to [get the account's transactions](#4-get-account-transactions)     |
| `bank_code`      | String         | The account's bank. Look up its name in [List Banks](#1-list-banks)         |
| `account_type`   | String         | `bank_account` or `card`                                                    |
| `account_name`   | String         | The bank's product name                                                     |
| `account_number` | String         | Always ends in 4 digits. Card numbers are masked, e.g. `4518-****-****-5678` |
| `holder_name`    | String         | The account holder                                                          |
| `balance`        | Number or null | Whole KRW. `null` for cards                                                 |

**Showing the account in the app:** use the bank name for `bank_code` plus the last 4 digits of `account_number`. For this example, that's `신한은행 6789`.

### 4. Get Account Transactions

Returns the transaction history of the token's account, newest first.

#### Endpoint

```
GET /accounts/{account_id}/transactions
```

#### Full URL

```
https://moa-bank-server.onrender.com/accounts/{account_id}/transactions
```

#### Headers

| Header          | Value                   |
| --------------- | ----------------------- |
| `Authorization` | `Bearer <access_token>` |

#### Query Parameters

Both are optional and **inclusive**, in Korea time (KST). Leave one out to leave that end of the range open.

| Parameter   | Type                | Description            | Example      |
| ----------- | ------------------- | ---------------------- | ------------ |
| `startDate` | String (YYYY-MM-DD) | First day of the range | `2026-10-01` |
| `endDate`   | String (YYYY-MM-DD) | Last day of the range  | `2026-10-31` |

#### Example Request

```bash
curl "https://moa-bank-server.onrender.com/accounts/acc_002/transactions?startDate=2026-10-01&endDate=2026-10-31" \
  -H "Authorization: Bearer tok_demo_7f3a"
```

#### Response

```json
{
    "data": [
        {
            "transaction_id": "mb_90004",
            "account_id": "acc_002",
            "merchant_name": "쿠팡(주)",
            "amount": 45900,
            "type": "debit",
            "status": "approved",
            "approved_at": "2026-10-28T00:00:00.000+09:00"
        },
        {
            "transaction_id": "mb_90001",
            "account_id": "acc_002",
            "merchant_name": "스타벅스 강남점",
            "amount": 5600,
            "type": "debit",
            "status": "approved",
            "approved_at": "2026-10-27T00:00:00.000+09:00"
        }
    ]
}
```

| Field            | Type   | Description                                                                 |
| ---------------- | ------ | --------------------------------------------------------------------------- |
| `transaction_id` | String | Stable ID. Store it as `external_id` in the app database                    |
| `account_id`     | String | The account the transaction belongs to                                      |
| `merchant_name`  | String | Raw name with the branch, e.g. `스타벅스 강남점`. Categorizing it is the app's job |
| `amount`         | Number | Whole KRW, always positive                                                  |
| `type`           | String | `debit` (money out) or `credit` (money in)                                  |
| `status`         | String | `approved` or `cancelled`                                                   |
| `approved_at`    | String | ISO 8601 date-time in KST (`+09:00`)                                        |

#### Errors

| Status | Error             | When                                                                    |
| ------ | ----------------- | ----------------------------------------------------------------------- |
| `400`  | `invalid_request` | A date isn't a real `YYYY-MM-DD` date, or `startDate` is after `endDate` |
| `404`  | `not_found`       | `account_id` isn't the token's account, even if the same person owns it |

### 5. Simulate New Payment

Creates an approved transaction as if a payment just happened at the bank. A bank account's balance changes with it; cards have no balance. No token is needed: this stands in for the bank's side, so you can fire it from Postman or curl during a demo.

#### Endpoint

```
POST /demo/transaction
```

#### Full URL

```
https://moa-bank-server.onrender.com/demo/transaction
```

#### Request Body

Send the request as `application/json`.

| Parameter       | Type   | Description                                                                                       | Example                     |
| --------------- | ------ | ------------------------------------------------------------------------------------------------- | --------------------------- |
| `account_id`    | String | The account or card that pays                                                                     | `acc_002`                   |
| `merchant_name` | String | Optional. Leave it out to get a random merchant, branch and amount from the merchant catalog       | `스타벅스 홍대점`            |
| `amount`        | Number | Required if `merchant_name` is given. Positive whole KRW                                          | `6100`                      |
| `type`          | String | Optional. `debit` (default) or `credit`                                                           | `debit`                     |
| `approved_at`   | String | Optional. ISO 8601 date-time; defaults to now                                                     | `2026-11-13T12:30:00+09:00` |

#### Example Request

```bash
# A random purchase
curl -X POST https://moa-bank-server.onrender.com/demo/transaction \
  -H "Content-Type: application/json" \
  -d '{"account_id": "acc_002"}'

# A specific purchase
curl -X POST https://moa-bank-server.onrender.com/demo/transaction \
  -H "Content-Type: application/json" \
  -d '{"account_id": "acc_002", "merchant_name": "스타벅스 홍대점", "amount": 6100}'
```

#### Response

Returns `201` with the new transaction, in the same shape as [Get Account Transactions](#4-get-account-transactions).

```json
{
    "data": {
        "transaction_id": "mb_f230e38a7e",
        "account_id": "acc_002",
        "merchant_name": "스타벅스 홍대점",
        "amount": 6100,
        "type": "debit",
        "status": "approved",
        "approved_at": "2026-11-24T15:20:41.512+09:00"
    }
}
```

#### Errors

| Status | Error             | When                                    |
| ------ | ----------------- | --------------------------------------- |
| `400`  | `invalid_request` | A parameter is missing or invalid       |
| `404`  | `not_found`       | There's no account with that `account_id` |

### 6. Open New Account or Card

Opens a bank account or card with its own username and password, as if someone had signed up at the bank. Use it to get test accounts that don't mix with Kim Minji's or your teammates'. Then connect it through [Log In and Get Access Token](#2-log-in-and-get-access-token) with its `bank_code`, `login_id` and `password`. No token is needed.

#### Endpoint

```
POST /demo/accounts
```

#### Full URL

```
https://moa-bank-server.onrender.com/demo/accounts
```

#### Request Body

Send the request as `application/json`.

| Parameter        | Type   | Description                                                                                                 | Example          |
| ---------------- | ------ | ----------------------------------------------------------------------------------------------------------- | ---------------- |
| `bank_code`      | String | The bank, from [List Banks](#1-list-banks)                                                                  | `004`            |
| `account_type`   | String | `bank_account` or `card`                                                                                    | `bank_account`   |
| `account_name`   | String | The product name                                                                                            | `KB Checking`    |
| `holder_name`    | String | The account holder                                                                                          | `Lee Jisoo`      |
| `login_id`       | String | The username for logging in. Must not be taken at this bank yet; other banks can have the same one          | `jisoo.demo`     |
| `password`       | String | The password for logging in                                                                                 | `pass1234`       |
| `account_number` | String | Optional; generated if left out. Only digits, `-` and `*`, ending in 4 digits. Must not be taken at this bank yet | `352-618-904127` |
| `balance`        | Number | Optional. Bank accounts only: whole KRW, 0 or more; defaults to 0. Leave it out for cards                   | `500000`         |

#### Example Request

```bash
curl -X POST https://moa-bank-server.onrender.com/demo/accounts \
  -H "Content-Type: application/json" \
  -d '{
    "bank_code": "004",
    "account_type": "bank_account",
    "account_name": "KB Checking",
    "holder_name": "Lee Jisoo",
    "login_id": "jisoo.demo",
    "password": "pass1234",
    "balance": 500000
  }'
```

#### Response

Returns `201` with the new account, in the same shape as [Get Connected Account](#3-get-connected-account). The `login_id` and `password` aren't returned.

```json
{
    "data": {
        "account_id": "acc_8b31d07a6e",
        "bank_code": "004",
        "account_type": "bank_account",
        "account_name": "KB Checking",
        "account_number": "352-618-904127",
        "holder_name": "Lee Jisoo",
        "balance": 500000
    }
}
```

#### Errors

| Status | Error             | When                                                       |
| ------ | ----------------- | ---------------------------------------------------------- |
| `400`  | `invalid_request` | A parameter is missing or invalid                          |
| `404`  | `not_found`       | There's no bank with that `bank_code`                      |
| `409`  | `conflict`        | The `login_id` or `account_number` is already taken at this bank |

Accounts opened this way are deleted when the demo data is reseeded.

### 7. Health Check

Returns the server status. No token is needed. Use it to wake the server up before a demo.

#### Endpoint

```
GET /health
```

#### Full URL

```
https://moa-bank-server.onrender.com/health
```

#### Response

```json
{
    "status": "ok"
}
```

## Notes

- **Errors** outside the login endpoint look like `{ "error": "<code>", "message": "..." }`.
- **Times** are Korea time (KST, UTC+9). **Amounts** are whole KRW.
- **The first request after a quiet period is slow.** The server sleeps after 15 minutes without requests and takes up to about a minute to wake up. Give the app's HTTP client a timeout of at least 60 seconds.
- **Don't poll too often.** Fetch transactions on pull-to-refresh, when the app opens, or at most every 30 seconds while the screen is visible. The database has a daily free limit that the whole team shares.
- **On Windows,** run the curl examples in Git Bash, or use the Postman collection.
