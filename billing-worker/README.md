# Any Video Downloader — Paddle Lifetime Billing Worker

A lightweight, zero-database Cloudflare Worker that powers the **$4.99 One-Time Lifetime Pro** purchase and secure server-side license verification without exposing any Paddle API keys in the Android APK or GitHub repository.

## Endpoints
- `GET /` — Hosted Paddle.js one-time checkout page (returns the user's `txn_...` ID and deep-links back into the Android app via `anyvideodownloader://activate?txn=txn_...`).
- `POST /verify` — Verifies `{ "license_key": "txn_..." }` against the Paddle API (`status` is `completed`/`paid`, matches `PADDLE_PRICE_ID`, and has no approved refund).

## Setup (Sandbox first, then Production)

1. **Create your catalog in Paddle Dashboard** ([Sandbox](https://sandbox-vendors.paddle.com/products) or [Live](https://vendors.paddle.com/products)):
   - **Product**: `Any Video Downloader Pro` (Tax category: `Standard`)
   - **One-time Price**: `$4.99 USD`, Quantity `1–1` (leave recurring/billing cycle off) → copy `pri_...`
   - **Client-side Token** (Settings → Authentication → Client-side tokens) → copy `test_...` (or `live_...`)
   - **API Key** (Settings → Authentication → API keys) with read-only permissions: `transaction.read` and `adjustment.read`

2. **Configure `wrangler.toml`**:
   - Set `PADDLE_ENV` (`"sandbox"` or `"production"`), `PADDLE_CLIENT_TOKEN`, and `PADDLE_PRICE_ID`.

3. **Set your secret API key & deploy**:
   ```bash
   cd billing-worker
   npx wrangler login
   npx wrangler secret put PADDLE_API_KEY
   npx wrangler deploy
   ```

4. **Set Paddle Default Payment Link**:
   - In Paddle Dashboard → **Checkout → Checkout settings → Default payment link**, set your deployed Worker URL (e.g. `https://avd-paddle-billing.<your-subdomain>.workers.dev`).

5. **Wire into your Android build (`local.properties` or GitHub Actions Secrets)**:
   ```properties
   PADDLE_CHECKOUT_URL=https://avd-paddle-billing.<your-subdomain>.workers.dev/
   LICENSE_VERIFY_URL=https://avd-paddle-billing.<your-subdomain>.workers.dev/verify
   ```
