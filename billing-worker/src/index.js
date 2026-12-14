/**
 * Any Video Downloader — Paddle Billing Checkout, License Verification & Webhook Worker
 *
 * Hosts endpoints on Cloudflare Workers (free tier, 100% safe to host on GitHub):
 *   GET  /        -> Mobile-friendly Paddle.js one-time lifetime Pro checkout page
 *   POST /verify  -> Server-side Paddle Transaction verification for the Android app
 *   POST /webhook -> Verified Paddle webhook receiver (dynamic IP allowlist + HMAC signature)
 *
 * Secrets (set via `wrangler secret put`, NEVER commit):
 *   PADDLE_API_KEY         - Read-only Paddle API key (`transaction.read`, `adjustment.read`)
 *   PADDLE_WEBHOOK_SECRET  - Notification destination signing secret (`pdl_ntfset_...`)
 *
 * Non-secret env vars (set in wrangler.toml or Cloudflare Dashboard):
 *   PADDLE_ENV           - "production" (default) or "sandbox"
 *   PADDLE_CLIENT_TOKEN  - Public Paddle.js client-side token (`live_...` or `test_...`)
 *   PADDLE_PRICE_ID      - One-time Pro Lifetime Price ID (`pri_...`)
 */

const PADDLE_API_BASE = "https://api.paddle.com";
const TXN_ID_PATTERN = /^txn_[a-z0-9]{26}$/;
const IP_CACHE_TTL_MS = 60 * 60 * 1000; // 1 hour
const WEBHOOK_MAX_AGE_SECONDS = 300; // 5-minute replay tolerance

let cachedIps = { expiresAt: 0, ips: new Set() };

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders() });
    }

    if (url.pathname === "/verify" && request.method === "POST") {
      return handleVerify(request, env);
    }

    if (url.pathname === "/webhook" && request.method === "POST") {
      return handleWebhook(request, env);
    }

    if ((url.pathname === "/" || url.pathname === "/checkout") && request.method === "GET") {
      return handleCheckoutPage(env);
    }

    return jsonResponse({ error: "Not found" }, 404);
  },
};

async function handleVerify(request, env) {
  if (!env.PADDLE_API_KEY || !env.PADDLE_PRICE_ID) {
    return jsonResponse({ valid: false, reason: "Server is not configured." }, 500);
  }

  let body;
  try {
    body = await request.json();
  } catch {
    return jsonResponse({ valid: false, reason: "Invalid JSON body." }, 400);
  }

  const txnId = typeof body?.license_key === "string" ? body.license_key.trim() : "";
  if (!TXN_ID_PATTERN.test(txnId)) {
    return jsonResponse({ valid: false, reason: "Invalid Paddle Transaction ID format." }, 400);
  }

  const headers = {
    Authorization: `Bearer ${env.PADDLE_API_KEY}`,
    Accept: "application/json",
  };

  try {
    // 1. Verify transaction exists, is paid/completed, and includes the Pro Lifetime price.
    const txnRes = await fetch(`${PADDLE_API_BASE}/transactions/${txnId}`, { headers });
    if (txnRes.status === 404) {
      return jsonResponse({ valid: false, reason: "Transaction not found." }, 200);
    }
    if (!txnRes.ok) {
      return jsonResponse({ valid: false, reason: "Upstream verification error." }, 502);
    }

    const txnPayload = await txnRes.json();
    const txn = txnPayload?.data;
    const isPaid = txn?.status === "completed" || txn?.status === "paid";
    const items = Array.isArray(txn?.items) ? txn.items : [];
    const hasProPrice = items.some((item) => item?.price?.id === env.PADDLE_PRICE_ID);

    if (!isPaid || !hasProPrice) {
      return jsonResponse(
        { valid: false, reason: "Transaction is not a completed Pro Lifetime purchase." },
        200
      );
    }

    // 2. Reject transactions with approved refunds (when adjustment.read is granted).
    const adjRes = await fetch(
      `${PADDLE_API_BASE}/adjustments?transaction_id=${txnId}&action=refund&status=approved`,
      { headers }
    );
    if (adjRes.ok) {
      const adjPayload = await adjRes.json();
      if (Array.isArray(adjPayload?.data) && adjPayload.data.length > 0) {
        return jsonResponse({ valid: false, reason: "Transaction was refunded." }, 200);
      }
    }

    return jsonResponse({ valid: true, transaction_id: txn.id }, 200);
  } catch {
    return jsonResponse({ valid: false, reason: "Verification request failed." }, 502);
  }
}

/**
 * Fetches Paddle's current live webhook source IPs dynamically from https://api.paddle.com/ips
 * (addresses are in `data.ipv4_cidrs` as /32 CIDRs; never hard-coded).
 */
async function getAllowedPaddleIps() {
  const now = Date.now();
  if (cachedIps.expiresAt > now && cachedIps.ips.size > 0) {
    return cachedIps.ips;
  }

  const res = await fetch(`${PADDLE_API_BASE}/ips`, {
    headers: { Accept: "application/json" },
  });
  if (!res.ok) {
    throw new Error(`Failed to fetch Paddle IPs: HTTP ${res.status}`);
  }
  const payload = await res.json();
  const cidrs = Array.isArray(payload?.data?.ipv4_cidrs) ? payload.data.ipv4_cidrs : [];
  const ips = new Set(
    cidrs
      .filter((c) => typeof c === "string" && c.endsWith("/32"))
      .map((c) => c.slice(0, -3))
  );

  cachedIps = { expiresAt: now + IP_CACHE_TTL_MS, ips };
  return ips;
}

async function verifyPaddleSignature(rawBody, signatureHeader, secret) {
  if (!signatureHeader || !secret) return false;

  const parts = Object.fromEntries(
    signatureHeader.split(";").map((part) => {
      const idx = part.indexOf("=");
      return idx === -1 ? [part.trim(), ""] : [part.slice(0, idx).trim(), part.slice(idx + 1).trim()];
    })
  );

  const ts = parts.ts;
  const h1 = parts.h1;
  if (!ts || !h1) return false;

  const tsNum = Number(ts);
  if (!Number.isFinite(tsNum) || Math.abs(Math.floor(Date.now() / 1000) - tsNum) > WEBHOOK_MAX_AGE_SECONDS) {
    return false;
  }

  const encoder = new TextEncoder();
  const key = await crypto.subtle.importKey(
    "raw",
    encoder.encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sigBuf = await crypto.subtle.sign("HMAC", key, encoder.encode(`${ts}:${rawBody}`));
  const computedHex = Array.from(new Uint8Array(sigBuf))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");

  return timingSafeEqualHex(computedHex, h1.toLowerCase());
}

function timingSafeEqualHex(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

async function handleWebhook(request, env) {
  if (!env.PADDLE_WEBHOOK_SECRET) {
    return jsonResponse({ error: "Webhook secret not configured." }, 500);
  }

  // 1. Dynamic IP allowlist from Paddle's live `/ips` endpoint (rejects non-Paddle sources).
  const clientIp = request.headers.get("CF-Connecting-IP") || "";
  try {
    let allowedIps = await getAllowedPaddleIps();
    if (!allowedIps.has(clientIp)) {
      // Refresh once in case Paddle rotated IPs within the cache window.
      cachedIps.expiresAt = 0;
      allowedIps = await getAllowedPaddleIps();
      if (!allowedIps.has(clientIp)) {
        return jsonResponse({ error: "Forbidden IP" }, 403);
      }
    }
  } catch {
    return jsonResponse({ error: "Could not verify Paddle source IP" }, 503);
  }

  // 2. Verify Paddle-Signature HMAC over the exact raw request body.
  const rawBody = await request.text();
  const sigHeader = request.headers.get("Paddle-Signature") || "";
  const isValidSig = await verifyPaddleSignature(rawBody, sigHeader, env.PADDLE_WEBHOOK_SECRET);
  if (!isValidSig) {
    return jsonResponse({ error: "Invalid signature" }, 401);
  }

  let event;
  try {
    event = JSON.parse(rawBody);
  } catch {
    return jsonResponse({ error: "Invalid JSON" }, 400);
  }

  // Structured log (visible in Cloudflare Workers Logs & Traces; never logs secrets/PII).
  console.log(
    JSON.stringify({
      event_id: event?.event_id,
      event_type: event?.event_type,
      occurred_at: event?.occurred_at,
      transaction_id: event?.data?.id,
      status: event?.data?.status,
    })
  );

  return jsonResponse({ received: true }, 200);
}

function handleCheckoutPage(env) {
  const clientToken = escapeHtml(env.PADDLE_CLIENT_TOKEN || "");
  const priceId = escapeHtml(env.PADDLE_PRICE_ID || "");

  const html = `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Any Video Downloader Pro — Lifetime Unlock ($4.99)</title>
  <script src="https://cdn.paddle.com/paddle/v2/paddle.js"></script>
  <style>
    body { font-family: system-ui, -apple-system, sans-serif; background: #0f172a; color: #f8fafc; margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center; padding: 20px; }
    .card { background: #1e293b; border-radius: 16px; max-width: 440px; width: 100%; padding: 28px; box-shadow: 0 20px 50px rgba(0,0,0,.35); text-align: center; }
    h1 { margin: 0 0 8px; font-size: 22px; }
    .price { font-size: 36px; font-weight: 800; color: #38bdf8; margin: 12px 0; }
    .sub { color: #94a3b8; font-size: 14px; margin-bottom: 20px; }
    ul { text-align: left; color: #cbd5e1; padding-left: 20px; margin: 0 0 24px; line-height: 1.7; }
    button, a.btn { display: block; width: 100%; box-sizing: border-box; background: #4f46e5; color: #fff; border: 0; border-radius: 10px; padding: 14px 18px; font-size: 16px; font-weight: 600; cursor: pointer; text-decoration: none; margin-top: 10px; }
    button.secondary { background: #334155; }
    .txn { background: #0f172a; padding: 12px; border-radius: 8px; font-family: monospace; font-size: 13px; word-break: break-all; margin: 14px 0; color: #4ade80; }
    .hidden { display: none; }
    .warn { color: #fca5a5; font-size: 13px; margin-top: 12px; }
  </style>
</head>
<body>
  <div class="card">
    <h1>Any Video Downloader Pro</h1>
    <div class="price">$4.99</div>
    <div class="sub">One-time payment • Lifetime access • No subscription</div>
    <ul>
      <li>4K &amp; 1080p high-resolution video downloads</li>
      <li>Completely ad-free experience</li>
      <li>One-time purchase — never billed again</li>
    </ul>

    <div id="buy-section">
      <button id="btn-buy" type="button">Unlock Lifetime Pro — $4.99</button>
      <div id="error-msg" class="warn hidden"></div>
    </div>

    <div id="success-section" class="hidden">
      <h2>Payment Complete!</h2>
      <p class="sub">Tap below to activate Pro in the app, or copy your Transaction ID:</p>
      <div id="txn-display" class="txn"></div>
      <a id="btn-open-app" class="btn" href="#">Open App &amp; Activate Pro</a>
      <button id="btn-copy" class="secondary" type="button">Copy Transaction ID</button>
    </div>
  </div>

  <script>
    const CLIENT_TOKEN = ${JSON.stringify(clientToken)};
    const PRICE_ID = ${JSON.stringify(priceId)};

    const errorEl = document.getElementById("error-msg");
    const buySection = document.getElementById("buy-section");
    const successSection = document.getElementById("success-section");
    const txnDisplay = document.getElementById("txn-display");
    const openAppBtn = document.getElementById("btn-open-app");
    const copyBtn = document.getElementById("btn-copy");

    function showError(msg) {
      errorEl.textContent = msg;
      errorEl.classList.remove("hidden");
    }

    function showSuccess(txnId) {
      buySection.classList.add("hidden");
      successSection.classList.remove("hidden");
      txnDisplay.textContent = txnId;
      openAppBtn.href = "anyvideodownloader://activate?txn=" + encodeURIComponent(txnId);
      copyBtn.onclick = () => {
        navigator.clipboard?.writeText(txnId);
        copyBtn.textContent = "Copied!";
      };
    }

    if (!CLIENT_TOKEN || !PRICE_ID) {
      showError("Checkout is not configured yet (missing PADDLE_CLIENT_TOKEN or PADDLE_PRICE_ID).");
    } else {
      Paddle.Initialize({
        token: CLIENT_TOKEN,
        eventCallback: (event) => {
          if (event?.name === "checkout.completed" && event?.data?.transaction_id) {
            showSuccess(event.data.transaction_id);
          }
        },
      });

      document.getElementById("btn-buy").addEventListener("click", () => {
        Paddle.Checkout.open({
          items: [{ priceId: PRICE_ID, quantity: 1 }],
          settings: { variant: "one-page", theme: "dark" },
        });
      });
    }
  </script>
</body>
</html>`;

  return new Response(html, {
    status: 200,
    headers: {
      "Content-Type": "text/html; charset=utf-8",
      "X-Content-Type-Options": "nosniff",
      "Referrer-Policy": "strict-origin-when-cross-origin",
    },
  });
}

function escapeHtml(str) {
  return str
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function corsHeaders() {
  return {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, Accept",
  };
}

function jsonResponse(payload, status = 200) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...corsHeaders(),
    },
  });
}
