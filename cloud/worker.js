/**
 * Zayn Play Cloud Worker API — single-file Worker, dashboard-paste-ready.
 *
 * ES modules format: `export default { fetch }`. No imports.
 * Bindings required (see wrangler.toml):
 *   - env.DB             D1 database `zayn-play-db`
 *   - env.PHOTOS         R2 bucket `zayn-play-photos`
 *   - env.SESSION_SECRET Worker secret (never in code, never logged)
 *   - env.GMAIL_CLIENT_ID / env.GMAIL_CLIENT_SECRET / env.GMAIL_REFRESH_TOKEN
 *     Worker secrets for OTP email via the Gmail API (never in code,
 *     never logged). The refresh token is minted once for
 *     zaynplayofficial@gmail.com with scope
 *     https://www.googleapis.com/auth/gmail.send.
 *   - OTP email goes through the Gmail API
 *     (https://gmail.googleapis.com/gmail/v1/users/me/messages/send).
 *     The mail is genuine Gmail, so SPF/DKIM pass; the free daily
 *     sending limit (~500/day) is far above OTP needs, and there is no
 *     trial to expire. MailChannels is DEAD for this use: it terminated
 *     its free Workers email API on 30 June 2024. SendGrid was used
 *     before this and then replaced: Twilio retired its permanent free
 *     plans on 27 May 2025, leaving only a 60-day trial, after which
 *     API sending stops.
 *
 * SECURITY (non-negotiable):
 *   - Plain OTP codes are NEVER stored or logged — only their SHA-256 hash.
 *   - Session tokens are NEVER stored or logged — only the SHA-256 hash of
 *     the token is stored as the sessions-row id, so a token can be looked
 *     up / revoked without ever persisting the token itself.
 *   - OTPs expire after 10 minutes; sessions expire after 30 days and can
 *     be revoked via /auth/signout.
 *   - The signing secret comes only from env.SESSION_SECRET.
 *
 * CPU BUDGET: every handler is kept lean (a single D1 query where possible,
 * no parsing/re-serialising of the sync snapshot) to stay inside the
 * 10 ms CPU free-tier budget per invocation.
 */

// ---------------------------------------------------------------------------
// Constants — one-line changeable values
// ---------------------------------------------------------------------------

// NOTE: the OTP email provider is the Gmail API, NOT MailChannels and
// NOT SendGrid — MailChannels TERMINATED its free Workers email API on
// 30 June 2024, and Twilio retired SendGrid's permanent free plans on
// 27 May 2025 (only a 60-day trial remains, after which sending stops).
// Gmail is fully free with no trial: the sender is
// zaynplayofficial@gmail.com, authorised once via OAuth with scope
// https://www.googleapis.com/auth/gmail.send. See README-deploy.md §3b
// for the setup steps.
const FROM_NAME = "Zayn Play";
const FROM_ADDRESS = "zaynplayofficial@gmail.com";

// Logo used by the OTP email template — embedded as an inline CID
// attachment (multipart/related), never fetched from a remote URL:
// a remote image is a spam signal and is blocked when images are off.
// This is the CURRENT Zayn Play app icon (Liked 16 ZAYN Wordmark,
// v2.1.32; 192x192 PNG, 13,001 bytes, SHA-256 7ffde392eff4a84fd2ca5f76ee4decad3124676994ffc7c68008c144aa75c6fc),
// base64-encoded. Referenced in the HTML as cid:zaynplay-logo.
const LOGO_BASE64 = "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";

// NOTE: replace with the bucket's real public r2.dev domain once public
// access is enabled for `zayn-play-photos` (dashboard: R2 -> bucket ->
// Settings -> Public access). Until then photo_url values use this pattern.
const R2_PUBLIC_BASE = "https://zayn-play-photos.r2.dev";

const GMAIL_TOKEN_URL = "https://oauth2.googleapis.com/token";
const GMAIL_SEND_URL = "https://gmail.googleapis.com/gmail/v1/users/me/messages/send";

const OTP_TTL_SECONDS = 600; // 10 minutes
const OTP_MAX_REQUESTS_PER_HOUR = 5;
const OTP_MAX_ATTEMPTS = 5;
const SESSION_TTL_SECONDS = 30 * 24 * 60 * 60; // 30 days
const MAX_PHOTO_BYTES = 2 * 1024 * 1024; // 2 MB
const MAX_SNAPSHOT_BYTES = 1900 * 1024; // ~1.86 MB guard for the sync snapshot (profiles make it bigger; D1 row limit is ~2 MB, so stay under)


const PHOTO_EXT_BY_MIME = {
  "image/jpeg": "jpg",
  "image/png": "png",
  "image/webp": "webp",
  "image/gif": "gif",
};

// ---------------------------------------------------------------------------
// Pure helpers (exported for unit/smoke testing; no env access)
// ---------------------------------------------------------------------------

export function base64urlEncode(bytes) {
  let binary = "";
  const arr = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  for (let i = 0; i < arr.length; i++) binary += String.fromCharCode(arr[i]);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export function base64urlDecode(str) {
  const padded = str.replace(/-/g, "+").replace(/_/g, "/");
  const binary = atob(padded + "=".repeat((4 - (padded.length % 4)) % 4));
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

export function base64urlEncodeText(text) {
  return base64urlEncode(new TextEncoder().encode(text));
}

export function base64urlDecodeText(str) {
  return new TextDecoder().decode(base64urlDecode(str));
}

export async function sha256Hex(text) {
  const digest = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode(text),
  );
  return [...new Uint8Array(digest)]
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

export async function hmacHex(keyText, dataText) {
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(keyText),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sig = await crypto.subtle.sign(
    "HMAC",
    key,
    new TextEncoder().encode(dataText),
  );
  return [...new Uint8Array(sig)]
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

// Constant-time-ish compare: always walks the full string so a wrong code
// does not fail faster than a nearly-right one. Returns false at once only
// when the lengths differ (hashes compared here are always equal length).
export function constantTimeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string") return false;
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

export function isValidEmail(email) {
  return (
    typeof email === "string" &&
    email.length <= 254 &&
    /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)
  );
}

// Sex is exactly "male" or "female" — nothing else (user decision
// 2026-11-29). The old values "other" / "prefer-not-to-say" are gone.
export const SEX_VALUES = ["male", "female"];

// Mobile number, loosely validated: optional leading +, then digits,
// spaces and dashes only, with 7–15 digits in total. No SMS verification
// exists on the free tier — the number is collected, never OTP-verified.
export function isValidMobileNumber(value) {
  if (typeof value !== "string") return false;
  const trimmed = value.trim();
  if (!/^\+?[0-9][0-9\s-]*$/.test(trimmed)) return false;
  const digits = trimmed.replace(/\D/g, "");
  return digits.length >= 7 && digits.length <= 15;
}

// Date of birth: exactly YYYY-MM-DD, a real calendar date (2026-02-30
// is rejected by the round-trip check), and not in the future.
// No age floor — the user set none.
export function isValidBirthDate(value) {
  if (typeof value !== "string") return false;
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value);
  if (!m) return false;
  const year = Number(m[1]);
  const month = Number(m[2]);
  const day = Number(m[3]);
  if (month < 1 || month > 12 || day < 1 || day > 31) return false;
  const d = new Date(Date.UTC(year, month - 1, day));
  if (d.getUTCFullYear() !== year || d.getUTCMonth() !== month - 1 || d.getUTCDate() !== day) return false;
  const now = new Date();
  const todayStr = `${now.getUTCFullYear()}-${String(now.getUTCMonth() + 1).padStart(2, "0")}-${String(now.getUTCDate()).padStart(2, "0")}`;
  return value <= todayStr;
}

// Validates the five sign-up profile fields the client collects BEFORE
// requesting an OTP (user decision 2026-11-29 — the form comes first,
// then the OTP). Returns { profile } with trimmed/normalised values on
// success, or { error } with one of: invalid_name,
// invalid_mobile_number, invalid_sex, invalid_birth_date. All five are
// required at sign-up; none is optional. The email itself is validated
// separately by the caller (isValidEmail).
export function validateSignupProfile(body) {
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    return { error: "invalid_name" };
  }
  const name = typeof body.name === "string" ? body.name.trim() : "";
  if (!name || name.length > 100) return { error: "invalid_name" };
  if (!isValidMobileNumber(body.mobile_number)) return { error: "invalid_mobile_number" };
  if (body.sex !== "male" && body.sex !== "female") return { error: "invalid_sex" };
  if (!isValidBirthDate(body.birth_date)) return { error: "invalid_birth_date" };
  return {
    profile: {
      name,
      mobile_number: body.mobile_number.trim(),
      sex: body.sex,
      birth_date: body.birth_date,
    },
  };
}

export function nowSeconds() {
  return Math.floor(Date.now() / 1000);
}

// Rate-limit math for OTP requests (pure, so it is unit-testable).
// Returns { allowed, requestCount, windowStart }.
// NOTE on schema: otp_codes uses email as its primary key, so there is only
// ever one row per email — the "count rows in the last hour" rule is
// implemented with the request_count / window_start counters on that row,
// which enforces exactly the same observable limit (max 5 per email/hour).
export function otpRequestAllowed(requestCount, windowStart, now) {
  if (!windowStart || now - windowStart >= 3600) {
    return { allowed: true, requestCount: 1, windowStart: now };
  }
  if (requestCount >= OTP_MAX_REQUESTS_PER_HOUR) {
    return { allowed: false, requestCount, windowStart };
  }
  return { allowed: true, requestCount: requestCount + 1, windowStart };
}

// Session token: base64url(userId + "." + expiryUnix + "." + nonce + "." +
// HMAC-SHA256(userId + "." + expiryUnix + "." + nonce, SESSION_SECRET)).
// The HMAC is hex-encoded inside the payload before the outer base64url.
// The nonce is a fresh crypto.randomUUID() per issuance: without it the
// token was deterministic per second, so two verifies in the same second
// minted the identical token and the sessions INSERT collided (UNIQUE
// constraint). A nonce makes every issuance unique.
export async function signSessionToken(userId, expiresAt, secret) {
  const nonce = crypto.randomUUID();
  const payload = `${userId}.${expiresAt}.${nonce}`;
  const mac = await hmacHex(secret, payload);
  return base64urlEncodeText(`${payload}.${mac}`);
}

// Verifies only the token's own signature + expiry (no DB). The sessions-row
// (revocation) check happens separately in verifySession().
export async function verifySessionTokenSignature(token, secret) {
  try {
    const decoded = base64urlDecodeText(token);
    const parts = decoded.split(".");
    if (parts.length !== 4) return null;
    const [userId, expiresAtStr, nonce, mac] = parts;
    const expiresAt = Number(expiresAtStr);
    if (!userId || !nonce || !Number.isInteger(expiresAt)) return null;
    if (expiresAt <= nowSeconds()) return null; // expired
    const expected = await hmacHex(secret, `${userId}.${expiresAt}.${nonce}`);
    if (!constantTimeEqual(mac, expected)) return null;
    return { userId, expiresAt };
  } catch {
    return null;
  }
}

// ---------------------------------------------------------------------------
// Email template — branded OTP email, inlined from email-template.js.
// Design 3 "Dark Card" (black-and-white), picked by the user
// 2026-12-16 from the B&W preview gallery: near-black background,
// dark card, white OTP bar, no red anywhere.
// Tables + inline styles + bgcolor only (email-client-safe),
// max-width 560px. The logo is embedded as an inline attachment
// and referenced by Content-ID (cid:zaynplay-logo) — no remote
// image is fetched.
// ---------------------------------------------------------------------------

const FONT_STACK = "-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif";

const BRAND = {
  name: 'Zayn Play',
  background: '#0a0a0c',
  card: '#17171b',
  border: '#2a2a31',
  text: '#ffffff',
  lead: '#a7a7b0',
  muted: '#8e8e96',
  footer: '#8a8a8e',
};

function escapeHtml(value) {
  return String(value)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

/**
 * Full HTML verification-code email.
 * @param {string} code - the 6-digit one-time code.
 * @param {string} logoUrl - Logo reference for the <img>: a "cid:..."
 *   Content-ID for the embedded attachment (preferred — no remote
 *   image is fetched), or an https:// URL. The current Zayn Play
 *   app icon (monochrome ZAYN wordmark, play triangle as the A).
 * @returns {string} Complete HTML email document.
 */
export function otpEmailHtml(code, logoUrl) {
  const safeCode = escapeHtml(code);
  const safeLogo = escapeHtml(logoUrl);
  const { name, background, card, border, text, lead, muted, footer } = BRAND;
  const font = FONT_STACK;

  return `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta name="color-scheme" content="dark">
<meta name="supported-color-schemes" content="dark">
<title>Your ${name} verification code</title>
</head>
<body style="margin:0;padding:0;background-color:${background};-webkit-text-size-adjust:100%;-ms-text-size-adjust:100%;">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" bgcolor="${background}" style="background-color:${background};">
<tr>
<td align="center" style="padding:22px 18px 24px 18px;">
<table role="presentation" width="560" cellpadding="0" cellspacing="0" border="0" style="width:100%;max-width:560px;">
<tr>
<td align="center" bgcolor="${card}" style="background-color:${card};border:1px solid ${border};border-radius:22px;padding:28px 20px 24px 20px;text-align:center;">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0">
<tr>
<td align="center" style="text-align:center;">
<img src="${safeLogo}" width="62" height="62" alt="${name}" style="display:block;margin:0 auto;border:0;border-radius:12px;">
</td>
</tr>
<tr>
<td align="center" style="padding:20px 0 7px 0;text-align:center;font-family:${font};font-size:21px;line-height:26px;font-weight:800;color:${text};">Your login code</td>
</tr>
<tr>
<td align="center" style="text-align:center;font-family:${font};font-size:13.5px;line-height:1.55;color:${lead};">Use this code to sign in to your ${name} account.</td>
</tr>
<tr>
<td align="center" style="padding:22px 0 0 0;">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0">
<tr>
<td align="center" bgcolor="#ffffff" style="background-color:#ffffff;border-radius:16px;padding:16px 6px;padding-left:calc(6px + 0.34em);text-align:center;font-family:${font};font-size:30px;line-height:36px;font-weight:800;letter-spacing:0.34em;color:#000000;">${safeCode}</td>
</tr>
</table>
</td>
</tr>
<tr>
<td align="center" style="padding:16px 0 0 0;text-align:center;font-family:${font};font-size:13px;line-height:19px;color:${muted};">This code expires in <b style="color:${text};">10 minutes</b>.</td>
</tr>
</table>
</td>
</tr>
<tr>
<td align="center" style="padding:18px 0 0 0;text-align:center;font-family:${font};font-size:11.5px;line-height:1.6;color:${footer};">Never share this code with anyone.<br>&copy; ${name}</td>
</tr>
</table>
</td>
</tr>
</table>
</body>
</html>`;
}

/**
 * Plain-text fallback for the same email.
 * @param {string} code - the 6-digit one-time code.
 * @returns {string} Plain-text email body.
 */
export function otpEmailText(code) {
  const { name } = BRAND;
  return `${name}

Your login code is:

${code}

Use this code to sign in to your ${name} account.
This code expires in 10 minutes.

Never share this code with anyone.
(c) ${name}`;
}

// ---------------------------------------------------------------------------
// OTP email sending — isolated in these functions so the provider can be
// swapped later without touching any handler. Provider: Gmail API
// (https://gmail.googleapis.com/gmail/v1/users/me/messages/send).
// Auth is OAuth 2.0: a refresh token (minted once for
// zaynplayofficial@gmail.com with scope
// https://www.googleapis.com/auth/gmail.send) is exchanged for a
// short-lived access token at https://oauth2.googleapis.com/token; the
// access token is cached in memory until shortly before it expires.
// Secrets come ONLY from env.GMAIL_CLIENT_ID / env.GMAIL_CLIENT_SECRET /
// env.GMAIL_REFRESH_TOKEN (Worker secrets, never in code, never logged).
// Gmail returns HTTP 200 with { "id": ... } on success; any other status
// is a send failure and is reported honestly — never silently treated
// as sent. The mail is genuine Gmail, so SPF/DKIM pass.
// ---------------------------------------------------------------------------

// In-memory access-token cache (per isolate). The token is cached until
// 60 s before its expiry; a 401 from the send call clears it and forces
// one refresh + one retry.
let cachedAccessToken = null;
let cachedAccessTokenExpiresAt = 0; // Unix seconds

export function clearGmailTokenCache() {
  cachedAccessToken = null;
  cachedAccessTokenExpiresAt = 0;
}

// Standard base64 (with padding) for MIME parts — NOT base64url: MIME
// base64 uses "+" and "/" and keeps the "=" padding.
export function base64EncodeText(text) {
  const bytes = new TextEncoder().encode(text);
  let binary = "";
  for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
  return btoa(binary);
}

function wrapBase64(b64) {
  return b64.replace(/(.{76})/g, "$1\r\n");
}

// Builds the raw RFC 2822 message for one OTP email:
// multipart/related — the branded HTML part (with the plain-text part
// as multipart/alternative inside) plus the logo PNG as an inline
// attachment referenced by Content-ID (cid:zaynplay-logo). No remote
// image is fetched: a remote image is a spam signal and is blocked
// when the reader has images off. Both text parts are base64-encoded
// (safe for the em dash in the description and any other non-ASCII).
// Exported so the harness can parse and verify the MIME structure.
export function buildOtpMime(to, code) {
  const relBoundary = `zaynplay-rel-${crypto.randomUUID()}`;
  const altBoundary = `zaynplay-alt-${crypto.randomUUID()}`;
  const lines = [
    `From: ${FROM_NAME} <${FROM_ADDRESS}>`,
    `To: ${to}`,
    "Subject: Your Zayn Play verification code",
    "MIME-Version: 1.0",
    `Content-Type: multipart/related; boundary="${relBoundary}"`,
    "",
    `--${relBoundary}`,
    `Content-Type: multipart/alternative; boundary="${altBoundary}"`,
    "",
    `--${altBoundary}`,
    `Content-Type: text/plain; charset="UTF-8"`,
    "Content-Transfer-Encoding: base64",
    "",
    wrapBase64(base64EncodeText(otpEmailText(code))),
    `--${altBoundary}`,
    `Content-Type: text/html; charset="UTF-8"`,
    "Content-Transfer-Encoding: base64",
    "",
    wrapBase64(base64EncodeText(otpEmailHtml(code, "cid:zaynplay-logo"))),
    `--${altBoundary}--`,
    "",
    `--${relBoundary}`,
    // NOTE: deliberately NO filename here — Gmail lists any MIME part
    // carrying a filename as a separate downloadable attachment card
    // ("zaynplay-logo.png"), even with Content-Disposition: inline.
    // Without a filename the part renders only inside the body via cid:.
    `Content-Type: image/png`,
    "Content-Transfer-Encoding: base64",
    "Content-ID: <zaynplay-logo>",
    `Content-Disposition: inline`,
    "",
    wrapBase64(LOGO_BASE64),
    `--${relBoundary}--`,
    "",
  ];
  return lines.join("\r\n");
}

// Exchanges the refresh token for a short-lived access token.
// Returns { token } on success, or { error } where error is one of:
//   "not_configured" — a Gmail secret is missing from env.
//   "invalid_grant"  — the refresh token is dead (revoked / expired /
//     wrong); the operator must mint a new one (see README §3b).
//   "token_failed"   — any other token-endpoint failure (network, 5xx).
// The caller must surface "invalid_grant" honestly instead of
// pretending the mail was sent.
export async function getGmailAccessToken(env, forceRefresh = false) {
  const now = nowSeconds();
  if (!forceRefresh && cachedAccessToken && now < cachedAccessTokenExpiresAt - 60) {
    return { token: cachedAccessToken };
  }
  const clientId = env.GMAIL_CLIENT_ID;
  const clientSecret = env.GMAIL_CLIENT_SECRET;
  const refreshToken = env.GMAIL_REFRESH_TOKEN;
  if (!clientId || !clientSecret || !refreshToken) {
    return { error: "not_configured" };
  }
  const params = new URLSearchParams({
    grant_type: "refresh_token",
    client_id: clientId,
    client_secret: clientSecret,
    refresh_token: refreshToken,
  });
  let res;
  try {
    res = await fetch(GMAIL_TOKEN_URL, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: params.toString(),
    });
  } catch {
    return { error: "token_failed" };
  }
  let data = null;
  try {
    data = await res.json();
  } catch {
    // Non-JSON error body — treated as a generic token failure below.
  }
  if (!res.ok || !data || typeof data.access_token !== "string") {
    if (data && data.error === "invalid_grant") return { error: "invalid_grant" };
    return { error: "token_failed" };
  }
  cachedAccessToken = data.access_token;
  const expiresIn = Number(data.expires_in) > 0 ? Number(data.expires_in) : 3600;
  cachedAccessTokenExpiresAt = now + expiresIn;
  return { token: cachedAccessToken };
}

// Sends one OTP email via the Gmail API.
// Returns { ok: true } on success, otherwise { ok: false, kind } where
// kind is one of:
//   "not_configured" — a Gmail secret is missing (operator error).
//   "invalid_grant"  — the refresh token is dead; mint a new one.
//   "rate_limited"   — Gmail answered 429 or 403 (quota / abuse guard).
//   "failed"         — any other failure (network, 5xx, unexpected body).
// A failed send is never reported as success.
export async function sendOtpEmail(to, code, env) {
  const tokenRes = await getGmailAccessToken(env);
  if (!tokenRes.token) {
    return { ok: false, kind: tokenRes.error || "failed" };
  }
  const raw = base64urlEncodeText(buildOtpMime(to, code));
  const sendOnce = async (accessToken) =>
    fetch(GMAIL_SEND_URL, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${accessToken}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ raw }),
    });
  let res;
  try {
    res = await sendOnce(tokenRes.token);
  } catch {
    return { ok: false, kind: "failed" };
  }
  if (res.status === 401) {
    // The access token may have expired between the cache check and the
    // send: clear the cache, refresh once, retry the send once. A second
    // 401 is a real failure, not a retry loop.
    clearGmailTokenCache();
    const retryToken = await getGmailAccessToken(env, true);
    if (!retryToken.token) {
      return { ok: false, kind: retryToken.error || "failed" };
    }
    try {
      res = await sendOnce(retryToken.token);
    } catch {
      return { ok: false, kind: "failed" };
    }
  }
  if (res.status === 200 || res.status === 201) {
    // Gmail answers 200 with { "id": "<message id>", ... }.
    return { ok: true };
  }
  if (res.status === 429 || res.status === 403) {
    return { ok: false, kind: "rate_limited" };
  }
  return { ok: false, kind: "failed" };
}

// ---------------------------------------------------------------------------
// Response helpers
// ---------------------------------------------------------------------------

function jsonResponse(status, obj) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

function errorResponse(status, code, message) {
  return jsonResponse(status, { error: code, message });
}

function photoUrlFor(photoKey) {
  return photoKey ? `${R2_PUBLIC_BASE}/${photoKey}` : null;
}

async function readJsonBody(request) {
  try {
    return await request.json();
  } catch {
    return null;
  }
}

// ---------------------------------------------------------------------------
// Auth helper — verifies a Bearer token and its sessions row.
// Returns { userId, sessionId, expiresAt } or null when invalid/revoked.
// Single D1 query: SELECT revoked FROM sessions WHERE id = ?.
// ---------------------------------------------------------------------------
async function verifySession(request, env) {
  const auth = request.headers.get("Authorization") || "";
  const match = /^Bearer\s+(.+)$/.exec(auth);
  if (!match) return null;
  const token = match[1].trim();
  if (!env.SESSION_SECRET) return null;
  const parsed = await verifySessionTokenSignature(token, env.SESSION_SECRET);
  if (!parsed) return null;
  // Session id is the SHA-256 of the token — the plain token is never stored.
  const sessionId = await sha256Hex(token);
  const row = await env.DB.prepare(
    "SELECT revoked FROM sessions WHERE id = ?",
  )
    .bind(sessionId)
    .first();
  if (!row || row.revoked) return null;
  return { userId: parsed.userId, sessionId, expiresAt: parsed.expiresAt };
}

async function requireAuth(request, env) {
  const session = await verifySession(request, env);
  if (!session) {
    return { session: null, response: errorResponse(401, "unauthorized", "Invalid or expired session token.") };
  }
  return { session, response: null };
}

// ---------------------------------------------------------------------------
// Handlers
// ---------------------------------------------------------------------------

// POST /auth/otp/request { email, purpose, ...signup profile fields }
// purpose is exactly "login" or "signup" (missing / any other value -> 400).
// NEW SIGN-UP FLOW (user decision 2026-11-29 — form first, then OTP):
// the client collects the five profile fields BEFORE requesting an OTP,
// and the signup request carries them:
//   { email, purpose: "signup", name, mobile_number, sex, birth_date }
// They are validated BEFORE any OTP is sent and before any row is
// written: a missing/invalid field -> 400 (invalid_name /
// invalid_mobile_number / invalid_sex / invalid_birth_date), no OTP
// sent, no otp_codes row created. A valid request stores the five fields
// on the otp_codes row so handleOtpVerify can create the user with them.
// Login requests carry no profile fields ({ email, purpose: "login" }).
// STRICT LOGIN (user decision 2026-11-29): the email is looked up in
// `users` FIRST, before any OTP is sent or stored:
//   - purpose "login" + no user row -> 404 account_not_found, no OTP sent,
//     no otp_codes row created. The app shows "account not found —
//     please sign up first".
//   - purpose "signup" + user row already exists -> 409 account_exists,
//     no OTP sent, no otp_codes row created. The app tells them to log
//     in instead.
// This intentionally reveals whether an email is registered — the user
// chose this over the previous always-{ok:true} behaviour, which never
// revealed whether the email exists.
// Rate limit: max 5 per email per hour (see otpRequestAllowed note above);
// it applies to requests that pass the existence check.
// Stores ONLY the SHA-256 hash of the code. Never logs the plain code.
async function handleOtpRequest(request, env) {
  const body = await readJsonBody(request);
  const email = body && typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
  if (!isValidEmail(email)) {
    return errorResponse(400, "invalid_email", "A valid email address is required.");
  }
  const purpose = body && typeof body.purpose === "string" ? body.purpose.trim() : "";
  if (purpose !== "login" && purpose !== "signup") {
    return errorResponse(400, "invalid_purpose", "purpose must be \"login\" or \"signup\".");
  }

  // Sign-up profile validation first: the form must be valid before the
  // existence check runs, and an invalid form never costs a rate-limit
  // slot, never sends an OTP and never writes a row.
  let signupProfile = null;
  if (purpose === "signup") {
    const validated = validateSignupProfile(body);
    if (validated.error) {
      return errorResponse(400, validated.error, "The sign-up details are incomplete or invalid.");
    }
    signupProfile = validated.profile;
  }

  // Strict-login existence check first: no OTP and no otp_codes row when
  // the purpose does not match the account's existence.
  await ensureBannedColumn(env);
  const existingUser = await env.DB.prepare(
    "SELECT id, banned FROM users WHERE email = ?",
  )
    .bind(email)
    .first();
  if (purpose === "login" && !existingUser) {
    return errorResponse(404, "account_not_found", "Account not found — please sign up first.");
  }
  if (purpose === "signup" && existingUser) {
    return errorResponse(409, "account_exists", "An account already exists for this email — please log in instead.");
  }
  // Email ban (V2.1.11): a banned account gets no OTP, ever — 403, and
  // no otp_codes row is written or touched.
  if (existingUser && existingUser.banned) {
    return errorResponse(403, "account_banned", "This account has been banned.");
  }

  const now = nowSeconds();
  // Single D1 query: fetch the (at most one) OTP row for this email.
  const row = await env.DB.prepare(
    "SELECT request_count, window_start FROM otp_codes WHERE email = ?",
  )
    .bind(email)
    .first();

  const decision = otpRequestAllowed(
    row ? row.request_count : 0,
    row ? row.window_start : 0,
    now,
  );
  if (!decision.allowed) {
    return errorResponse(429, "rate_limited", "Too many code requests. Please try again later.");
  }

  // 6-digit code from crypto randomness. The plain code lives only in this
  // local variable long enough to hash it and send the email — it is never
  // stored and never logged.
  const code = String(
    (crypto.getRandomValues(new Uint32Array(1))[0] % 900000) + 100000,
  );
  const codeHash = await sha256Hex(code);

  // Single upsert: replaces any previous (unexpired) code for this email.
  // The purpose is stored on the row so handleOtpVerify can enforce it
  // as defense-in-depth (a login code must never create a user). For
  // signup, the five profile fields are stored alongside, so verify can
  // create the user with them; for login they are stored as NULL, which
  // also clears any stale signup profile left on an earlier row for the
  // same email.
  await env.DB.prepare(
    `INSERT INTO otp_codes (email, code_hash, purpose, expires_at, attempts, requested_at, request_count, window_start, name, mobile_number, sex, birth_date)
     VALUES (?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?)
     ON CONFLICT(email) DO UPDATE SET
       code_hash = excluded.code_hash,
       purpose = excluded.purpose,
       expires_at = excluded.expires_at,
       attempts = 0,
       requested_at = excluded.requested_at,
       request_count = excluded.request_count,
       window_start = excluded.window_start,
       name = excluded.name,
       mobile_number = excluded.mobile_number,
       sex = excluded.sex,
       birth_date = excluded.birth_date`,
  )
    .bind(email, codeHash, purpose, now + OTP_TTL_SECONDS, now, decision.requestCount, decision.windowStart,
      signupProfile ? signupProfile.name : null,
      signupProfile ? signupProfile.mobile_number : null,
      signupProfile ? signupProfile.sex : null,
      signupProfile ? signupProfile.birth_date : null)
    .run();

  const mailResult = await sendOtpEmail(email, code, env);
  if (!mailResult.ok) {
    // The code row stays usable for a retry; the client only learns the
    // email could not be sent — the code itself is never returned.
    if (mailResult.kind === "not_configured" || mailResult.kind === "invalid_grant") {
      // Operator problem: a Gmail secret is missing, or the refresh
      // token is dead (revoked / expired / wrong) — mint a new refresh
      // token (see README §3b). Reported honestly as a 500, never as
      // a successful send.
      return errorResponse(500, "email_config_error", "The email service is not configured. Please try again later.");
    }
    if (mailResult.kind === "rate_limited") {
      // Gmail answered 429/403 (quota / abuse guard) — surfaced as-is.
      return errorResponse(429, "email_rate_limited", "The email service is busy. Please try again later.");
    }
    return errorResponse(500, "email_failed", "Could not send the verification email. Please try again.");
  }

  return jsonResponse(200, { ok: true });
}

// POST /auth/otp/verify { email, code }
// Max 5 verify attempts per code; expired codes rejected; on success the
// OTP row is deleted and a 30-day session token is issued.
async function handleOtpVerify(request, env) {
  const body = await readJsonBody(request);
  const email = body && typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
  const code = body && typeof body.code === "string" ? body.code.trim() : "";
  if (!isValidEmail(email) || !/^\d{6}$/.test(code)) {
    return errorResponse(400, "invalid_input", "A valid email and a 6-digit code are required.");
  }
  if (!env.SESSION_SECRET) {
    return errorResponse(500, "server_misconfigured", "Session secret is not configured.");
  }

  // Email ban (V2.1.11): a banned account cannot verify — 403 before any
  // OTP row is read or any attempt counted, so no session is ever issued.
  await ensureBannedColumn(env);
  const bannedUser = await env.DB.prepare(
    "SELECT banned FROM users WHERE email = ?",
  )
    .bind(email)
    .first();
  if (bannedUser && bannedUser.banned) {
    return errorResponse(403, "account_banned", "This account has been banned.");
  }

  const now = nowSeconds();
  const row = await env.DB.prepare(
    "SELECT code_hash, purpose, expires_at, attempts, name, mobile_number, sex, birth_date FROM otp_codes WHERE email = ?",
  )
    .bind(email)
    .first();
  // Same generic error whether the row is missing, expired or wrong, so an
  // attacker cannot probe which emails have a pending code.
  if (!row) {
    return errorResponse(401, "invalid_code", "The code is incorrect or has expired.");
  }
  if (row.attempts >= OTP_MAX_ATTEMPTS) {
    return errorResponse(429, "too_many_attempts", "Too many incorrect attempts. Please request a new code.");
  }
  if (now > row.expires_at) {
    return errorResponse(401, "code_expired", "The code has expired. Please request a new code.");
  }

  const codeHash = await sha256Hex(code);
  if (!constantTimeEqual(codeHash, row.code_hash)) {
    // One query: count this failed attempt.
    await env.DB.prepare("UPDATE otp_codes SET attempts = attempts + 1 WHERE email = ?")
      .bind(email)
      .run();
    return errorResponse(401, "invalid_code", "The code is incorrect or has expired.");
  }

  // Success: for purpose "signup", create the user WITH the five profile
  // fields stored on the OTP row at request time — the account is created
  // at verify, not before. For purpose "login", the user MUST already
  // exist — defense-in-depth against a login code ever creating an
  // account, and a login verify never creates or modifies profile fields.
  // The stored profile is re-validated here: a row with missing/invalid
  // profile data (e.g. requested before this change landed) must not
  // create a half-filled account — the code is discarded and the client
  // requests a fresh one.
  let user = await env.DB.prepare(
    "SELECT id, email, name, mobile_number, birth_date, photo_key, sex FROM users WHERE email = ?",
  )
    .bind(email)
    .first();
  if (row.purpose === "login" && !user) {
    return errorResponse(401, "invalid_code", "The code is incorrect or has expired.");
  }
  if (!user) {
    const validated = validateSignupProfile({
      name: row.name,
      mobile_number: row.mobile_number,
      sex: row.sex,
      birth_date: row.birth_date,
    });
    if (validated.error) {
      await env.DB.prepare("DELETE FROM otp_codes WHERE email = ?").bind(email).run();
      return errorResponse(400, "invalid_profile", "Your sign-up details could not be verified — please request a new code.");
    }
    const p = validated.profile;
    const id = crypto.randomUUID();
    await env.DB.prepare(
      "INSERT INTO users (id, email, name, mobile_number, birth_date, photo_key, sex, created_at) VALUES (?, ?, ?, ?, ?, NULL, ?, ?)",
    )
      .bind(id, email, p.name, p.mobile_number, p.birth_date, p.sex, now)
      .run();
    user = { id, email, name: p.name, mobile_number: p.mobile_number, birth_date: p.birth_date, photo_key: null, sex: p.sex };
  }

  await env.DB.prepare("DELETE FROM otp_codes WHERE email = ?").bind(email).run();

  const expiresAt = now + SESSION_TTL_SECONDS;
  const token = await signSessionToken(user.id, expiresAt, env.SESSION_SECRET);
  // Session id = SHA-256 of the token: the plain token is never stored.
  const sessionId = await sha256Hex(token);
  await env.DB.prepare(
    "INSERT INTO sessions (id, user_id, expires_at, revoked, created_at) VALUES (?, ?, ?, 0, ?) ON CONFLICT(id) DO NOTHING",
  )
    .bind(sessionId, user.id, expiresAt, now)
    .run();

  return jsonResponse(200, {
    ok: true,
    token,
    user: {
      id: user.id,
      email: user.email,
      name: user.name,
      mobile_number: user.mobile_number,
      birth_date: user.birth_date,
      photo_key: user.photo_key,
      sex: user.sex,
    },
  });
}

// GET /sync — returns the user's stored snapshot VERBATIM (raw body text).
async function handleSyncGet(request, env) {
  const { session, response } = await requireAuth(request, env);
  if (!session) return response;
  const row = await env.DB.prepare(
    "SELECT snapshot FROM backups WHERE user_id = ?",
  )
    .bind(session.userId)
    .first();
  if (!row) {
    return errorResponse(404, "no_backup", "No backup found for this user.");
  }
  // Byte-for-byte return: the stored text is sent as-is, never re-parsed.
  return new Response(row.snapshot, {
    status: 200,
    headers: { "Content-Type": "application/json" },
  });
}

// POST /sync — stores the raw request body text VERBATIM. The JSON is NOT
// parsed or re-serialised, so read-back is byte-equal (test requirement).
async function handleSyncPost(request, env) {
  const { session, response } = await requireAuth(request, env);
  if (!session) return response;
  const snapshot = await request.text();
  if (!snapshot) {
    return errorResponse(400, "empty_snapshot", "The sync snapshot body must not be empty.");
  }
  if (new TextEncoder().encode(snapshot).length > MAX_SNAPSHOT_BYTES) {
    return errorResponse(413, "snapshot_too_large", "The sync snapshot exceeds 1900 KB.");
  }
  const now = nowSeconds();
  await env.DB.prepare(
    `INSERT INTO backups (user_id, snapshot, updated_at) VALUES (?, ?, ?)
     ON CONFLICT(user_id) DO UPDATE SET snapshot = excluded.snapshot, updated_at = excluded.updated_at`,
  )
    .bind(session.userId, snapshot, now)
    .run();
  return jsonResponse(200, { ok: true, updated_at: now });
}

// GET /me — profile, including the public photo URL when a photo exists.
async function handleMe(request, env) {
  const { session, response } = await requireAuth(request, env);
  if (!session) return response;
  const user = await env.DB.prepare(
    "SELECT id, email, name, mobile_number, birth_date, photo_key, sex FROM users WHERE id = ?",
  )
    .bind(session.userId)
    .first();
  if (!user) {
    return errorResponse(404, "user_not_found", "User not found.");
  }
  return jsonResponse(200, {
    id: user.id,
    email: user.email,
    name: user.name,
    mobile_number: user.mobile_number,
    birth_date: user.birth_date,
    photo_key: user.photo_key,
    sex: user.sex,
    photo_url: photoUrlFor(user.photo_key),
  });
}

// PATCH /me — update profile fields.
// Exactly five profile fields exist (user decision 2026-11-29): name,
// mobile_number, sex, birth_date — collected at sign-up (form first,
// then OTP) and editable here — plus photo_key, set after a POST /photo
// upload. The profile photo is optional at sign-up and is NOT sent to
// the server then (no R2 bucket yet — photo upload is deferred); the
// client keeps the photo locally until /photo exists.
//   - name: display name, string, trimmed, max 100 chars.
//   - mobile_number: loosely validated — optional leading +, digits,
//     spaces and dashes, 7–15 digits.
//   - birth_date: YYYY-MM-DD, a real calendar date, not in the future.
//   - sex: controlled value only — 'male' | 'female' (anything else is
//     rejected, including the old 'other' / 'prefer-not-to-say').
//   - photo_key: R2 key, set after a /photo upload (string, max 255).
// Only the fields present in the body are updated; everything else is kept.
// All are nullable — sending null clears that field. Unknown fields
// (including the old birth_year / age) are ignored.
export function validateProfilePatch(body) {
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    return { error: "invalid_input" };
  }
  const updates = {};
  if ("name" in body) {
    if (body.name !== null && typeof body.name !== "string") return { error: "invalid_name" };
    const name = body.name === null ? null : body.name.trim();
    if (name !== null && name.length > 100) return { error: "invalid_name" };
    updates.name = name === "" ? null : name;
  }
  if ("mobile_number" in body) {
    if (body.mobile_number !== null && !isValidMobileNumber(body.mobile_number)) return { error: "invalid_mobile_number" };
    const mobile = body.mobile_number === null ? null : body.mobile_number.trim();
    updates.mobile_number = mobile === "" ? null : mobile;
  }
  if ("birth_date" in body) {
    if (body.birth_date !== null && !isValidBirthDate(body.birth_date)) return { error: "invalid_birth_date" };
    updates.birth_date = body.birth_date;
  }
  if ("photo_key" in body) {
    if (body.photo_key !== null && typeof body.photo_key !== "string") return { error: "invalid_photo_key" };
    if (typeof body.photo_key === "string" && body.photo_key.length > 255) return { error: "invalid_photo_key" };
    updates.photo_key = body.photo_key;
  }
  if ("sex" in body) {
    if (body.sex !== null && !SEX_VALUES.includes(body.sex)) return { error: "invalid_sex" };
    updates.sex = body.sex;
  }
  return { updates };
}

async function handleMePatch(request, env) {
  const { session, response } = await requireAuth(request, env);
  if (!session) return response;
  const body = await readJsonBody(request);
  const { updates, error } = validateProfilePatch(body);
  if (error) {
    return errorResponse(400, error, "Invalid profile field.");
  }
  const keys = Object.keys(updates);
  if (keys.length > 0) {
    const sets = keys.map((k) => `${k} = ?`).join(", ");
    const values = keys.map((k) => updates[k]);
    await env.DB.prepare(`UPDATE users SET ${sets} WHERE id = ?`)
      .bind(...values, session.userId)
      .run();
  }
  const user = await env.DB.prepare(
    "SELECT id, email, name, mobile_number, birth_date, photo_key, sex FROM users WHERE id = ?",
  )
    .bind(session.userId)
    .first();
  if (!user) {
    return errorResponse(404, "user_not_found", "User not found.");
  }
  return jsonResponse(200, {
    id: user.id,
    email: user.email,
    name: user.name,
    mobile_number: user.mobile_number,
    birth_date: user.birth_date,
    photo_key: user.photo_key,
    sex: user.sex,
    photo_url: photoUrlFor(user.photo_key),
  });
}

// POST /auth/signout — revokes this session (revoked = 1).
async function handleSignout(request, env) {
  const { session, response } = await requireAuth(request, env);
  if (!session) return response;
  await env.DB.prepare("UPDATE sessions SET revoked = 1 WHERE id = ?")
    .bind(session.sessionId)
    .run();
  return jsonResponse(200, { ok: true });
}

// POST /photo — image/* body, max 2 MB, stored as photos/<userId>.<ext>.
// Updates users.photo_key.
async function handlePhoto(request, env) {
  const { session, response } = await requireAuth(request, env);
  if (!session) return response;

  const contentType = (request.headers.get("Content-Type") || "").split(";")[0].trim().toLowerCase();
  if (!contentType.startsWith("image/")) {
    return errorResponse(400, "invalid_photo", "The request body must be an image.");
  }
  const ext = PHOTO_EXT_BY_MIME[contentType];
  if (!ext) {
    return errorResponse(400, "unsupported_image", "Supported image types: JPEG, PNG, WebP, GIF.");
  }
  const declaredLength = request.headers.get("Content-Length");
  if (declaredLength && Number(declaredLength) > MAX_PHOTO_BYTES) {
    return errorResponse(413, "photo_too_large", "Photos must be 2 MB or smaller.");
  }
  const bytes = await request.arrayBuffer();
  if (bytes.byteLength > MAX_PHOTO_BYTES) {
    return errorResponse(413, "photo_too_large", "Photos must be 2 MB or smaller.");
  }
  if (bytes.byteLength === 0) {
    return errorResponse(400, "invalid_photo", "The photo body must not be empty.");
  }

  const photoKey = `photos/${session.userId}.${ext}`;
  await env.PHOTOS.put(photoKey, bytes, {
    httpMetadata: { contentType },
  });
  await env.DB.prepare("UPDATE users SET photo_key = ? WHERE id = ?")
    .bind(photoKey, session.userId)
    .run();

  return jsonResponse(200, {
    ok: true,
    photo_key: photoKey,
    photo_url: photoUrlFor(photoKey),
  });
}

// ---------------------------------------------------------------------------
// Admin page — GET /admin (HTML) + GET /admin/stats (JSON) +
// POST /admin/user/ban + GET /admin/my-backup.
// Owner-only: the caller signs in with a Zayn Play account (email OTP,
// the same flow as the app) and the Worker allows only the owner's own
// account emails. No extra secret, no password in code (this file is
// public on GitHub), no new Cloudflare secret to set.
// The server only knows sign-ups, logins and last-sync times — never
// what a user watches (playback is local in the app and is never sent).
// ---------------------------------------------------------------------------
const OWNER_EMAILS = new Set([
  "zaynplayofficial@gmail.com",
]);

async function handleAdminStats(request, env) {
  const { session, response } = await requireOwner(request, env);
  if (!session) return response;
  await ensureBannedColumn(env);
  await dropProviderTables(env);
  const now = nowSeconds();
  const day = now - 86400;
  const week = now - 7 * 86400;
  const month = now - 30 * 86400;
  const count = async (sql, ...params) => {
    const row = await env.DB.prepare(sql).bind(...params).first();
    return row ? row.c : 0;
  };
  // Active = a session created OR a backup updated within the window.
  const activeCount = async (since) => count(
    `SELECT COUNT(DISTINCT user_id) AS c FROM (
       SELECT user_id FROM sessions WHERE created_at >= ?
       UNION
       SELECT user_id FROM backups WHERE updated_at >= ?
     )`,
    since, since,
  );
  const [totalUsers, signups24h, logins24h, syncedUsers, activeToday, active7d, active30d] = await Promise.all([
    count("SELECT COUNT(*) AS c FROM users"),
    count("SELECT COUNT(*) AS c FROM users WHERE created_at >= ?", day),
    count("SELECT COUNT(*) AS c FROM sessions WHERE created_at >= ?", day),
    count("SELECT COUNT(*) AS c FROM backups"),
    activeCount(day),
    activeCount(week),
    activeCount(month),
  ]);
  const latest = await env.DB.prepare(
    `SELECT u.email, u.name, u.mobile_number, u.sex, u.birth_date, u.created_at,
            u.banned, b.updated_at AS last_sync,
            (SELECT MAX(s.created_at) FROM sessions s WHERE s.user_id = u.id) AS last_login
     FROM users u LEFT JOIN backups b ON b.user_id = u.id
     ORDER BY u.created_at DESC LIMIT 50`,
  ).all();
  const recentLogins = await env.DB.prepare(
    `SELECT s.created_at, u.email, u.name FROM sessions s
     JOIN users u ON u.id = s.user_id
     ORDER BY s.created_at DESC LIMIT 20`,
  ).all();
  const myBackup = await env.DB.prepare(
    "SELECT LENGTH(snapshot) AS size, updated_at FROM backups WHERE user_id = ?",
  ).bind(session.userId).first();
  return jsonResponse(200, {
    ok: true,
    total_users: totalUsers,
    signups_24h: signups24h,
    logins_24h: logins24h,
    synced_users: syncedUsers,
    active_today: activeToday,
    active_users_7d: active7d,
    active_users_30d: active30d,
    latest_users: (latest.results || []).map((r) => ({
      email: r.email,
      name: r.name,
      mobile_number: r.mobile_number,
      sex: r.sex,
      birth_date: r.birth_date,
      created_at: r.created_at,
      last_login: r.last_login,
      last_sync: r.last_sync,
      banned: r.banned ? 1 : 0,
    })),
    recent_logins: (recentLogins.results || []).map((r) => ({
      email: r.email,
      name: r.name,
      created_at: r.created_at,
    })),
    my_backup: myBackup ? { size_bytes: myBackup.size, updated_at: myBackup.updated_at } : null,
  });
}

// ---------------------------------------------------------------------------
// Admin helpers — email ban (V2.1.11) + provider-table removal (V2.1.11).
// The provider ON/OFF control (V2.1.9) is GONE in V2.1.11: the app no
// longer fetches a provider list from this Worker, so GET /providers,
// GET/POST /admin/providers, GET /admin/repos, POST /admin/repo/load,
// POST /admin/repo/toggle and POST /admin/repo/delete are removed, the
// provider_controls + repos tables are dropped (they held only
// re-derivable provider metadata), and the admin panel has no repo UI.
// ---------------------------------------------------------------------------

// Owner gate shared by the admin JSON endpoints: valid session + email
// in OWNER_EMAILS. Returns { session, response } — response is non-null
// (401/403) when the caller is not the owner.
async function requireOwner(request, env) {
  const { session, response } = await requireAuth(request, env);
  if (!session) return { session: null, response };
  const user = await env.DB.prepare("SELECT email FROM users WHERE id = ?").bind(session.userId).first();
  if (!user || !OWNER_EMAILS.has(String(user.email).toLowerCase())) {
    return { session: null, response: errorResponse(403, "forbidden", "This account cannot use admin features.") };
  }
  return { session, response: null };
}

// Email ban (V2.1.11) — lazy migration, mirroring the idempotent-ensure
// pattern this file already used (CREATE TABLE IF NOT EXISTS + a
// module-level flag): the column is added on first use when missing.
// ALTER TABLE ... ADD COLUMN raises "duplicate column name" when the
// column already exists, so that expected error is swallowed; if the
// column is genuinely missing the SELECTs that follow fail honestly.
let bannedColumnEnsured = false;

async function ensureBannedColumn(env) {
  if (bannedColumnEnsured) return;
  bannedColumnEnsured = true;
  try {
    await env.DB.prepare(
      "ALTER TABLE users ADD COLUMN banned INTEGER NOT NULL DEFAULT 0",
    ).run();
  } catch {
    // Column already exists — nothing to do.
  }
}

// V2.1.11: drop the provider tables. They held only re-derivable
// provider metadata, and no code in this file reads them any more
// (verified by grep: zero remaining references to provider_controls or
// repos outside this function). Runs once per isolate, from the
// owner-only stats handler, so it never fires on a public request.
let providerTablesDropped = false;

async function dropProviderTables(env) {
  if (providerTablesDropped) return;
  providerTablesDropped = true;
  for (const table of ["provider_controls", "repos"]) {
    try {
      await env.DB.prepare(`DROP TABLE IF EXISTS ${table}`).run();
    } catch {
      // Already gone, or the live DB never had them — nothing to do.
    }
  }
}

// POST /admin/user/ban { email, banned } — owner-only. banned must be
// 0 or 1. Banning also revokes every session of that user, so a banned
// account is signed out everywhere at once. Unknown email -> 404.
async function handleAdminUserBan(request, env) {
  const { session, response } = await requireOwner(request, env);
  if (!session) return response;
  await ensureBannedColumn(env);
  const body = await readJsonBody(request);
  const email = body && typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
  const banned = body && body.banned;
  if (!isValidEmail(email)) {
    return errorResponse(400, "invalid_email", "A valid email address is required.");
  }
  if (banned !== 0 && banned !== 1) {
    return errorResponse(400, "invalid_banned", "banned must be 0 or 1.");
  }
  const user = await env.DB.prepare("SELECT id, email FROM users WHERE email = ?").bind(email).first();
  if (!user) {
    return errorResponse(404, "user_not_found", "No account exists for that email.");
  }
  await env.DB.prepare("UPDATE users SET banned = ? WHERE email = ?").bind(banned, email).run();
  if (banned === 1) {
    await env.DB.prepare("UPDATE sessions SET revoked = 1 WHERE user_id = ?").bind(user.id).run();
  }
  return jsonResponse(200, { ok: true, email: user.email, banned });
}

// GET /admin/my-backup — owner-only. Returns the OWNER's own cloud backup
// snapshot as a file download. Honest 404 when the owner has no backup.
async function handleAdminMyBackup(request, env) {
  const { session, response } = await requireOwner(request, env);
  if (!session) return response;
  const row = await env.DB.prepare(
    "SELECT snapshot, updated_at FROM backups WHERE user_id = ?",
  ).bind(session.userId).first();
  if (!row) {
    return errorResponse(404, "no_backup", "You have no cloud backup yet.");
  }
  const d = new Date(row.updated_at * 1000);
  const date = `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, "0")}-${String(d.getUTCDate()).padStart(2, "0")}`;
  return new Response(row.snapshot, {
    status: 200,
    headers: {
      "Content-Type": "application/json",
      "Content-Disposition": `attachment; filename="zaynplay-backup-${date}.json"`,
    },
  });
}

// Small self-contained admin page (no external resources). The login is
// the same email-OTP flow as the app; the token lives in sessionStorage.
export function adminPageHtml() {
  return `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Zayn Play — Admin</title>
<style>
/* Glass Dark (#7) — glassmorphism dark dashboard.
   Stats: stat cards with mini bar charts. Users: compact list rows with
   avatars. Logins: small table. Layout: no navigation, single column. */
*{box-sizing:border-box}
body{margin:0;background:#0A0A0F;color:#F4F6F9;font-family:-apple-system,'Segoe UI',Roboto,Arial,sans-serif}
.wrap{max-width:920px;margin:0 auto;padding:20px 16px 48px}
.muted{color:#9AA5B5}
.small{font-size:12px}
/* --- login view --- */
.login-view{display:flex;justify-content:center;padding:32px 0}
.login-card{width:360px;max-width:100%;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.14);border-radius:14px;padding:24px;text-align:center}
.login-card img.logo-img{width:64px;height:64px;border-radius:16px}
.login-card h3{margin:12px 0 4px;font-size:18px}
.login-card label{display:block;text-align:left;font-size:13px;font-weight:600;margin:14px 0 4px}
.login-card input{width:100%;box-sizing:border-box;padding:10px 12px;background:#0A0A0F;border:1px solid #333;border-radius:8px;font-size:14px;color:#fff}
.btn-primary{display:block;width:100%;margin-top:12px;padding:11px;border:0;border-radius:8px;background:linear-gradient(135deg,#ff5147,#b3000c);color:#fff;font-weight:700;font-size:14px;cursor:pointer}
/* --- dashboard shell --- */
.dash-shell{background:linear-gradient(160deg,#14161D,#0A0A0F);border:1px solid rgba(255,255,255,.14);border-radius:12px;overflow:hidden}
.dash-header{display:flex;align-items:center;gap:10px;padding:12px 16px;border-bottom:1px solid rgba(255,255,255,.14)}
.dash-header img.logo-img{width:34px;height:34px;border-radius:9px}
.brand{font-weight:800;font-size:16px}
.spacer{flex:1}
.dash-body{padding:16px}
.btn-glass{padding:7px 12px;border:1px solid rgba(255,255,255,.2);border-radius:8px;background:rgba(255,255,255,.06);font-size:13px;color:#F4F6F9;cursor:pointer}
.btn{background:linear-gradient(135deg,#ff5147,#b3000c);color:#fff;border:0;border-radius:8px;padding:11px 18px;font-weight:700;cursor:pointer;margin:4px 4px 4px 0}
.btn2{background:rgba(255,255,255,.06);color:#F4F6F9;border:1px solid rgba(255,255,255,.2);border-radius:8px;padding:11px 18px;font-weight:700;cursor:pointer;margin:4px 4px 4px 0}
.badge-banned{display:inline-block;background:#b3000c;color:#fff;font-size:11px;font-weight:700;border-radius:6px;padding:2px 7px;margin-left:6px;vertical-align:middle}
.btn-danger{background:#b3000c;color:#fff;border:0;border-radius:8px;padding:8px 14px;font-weight:700;cursor:pointer;flex-shrink:0}
.chip{display:inline-block;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.14);border-radius:999px;padding:6px 12px;font-size:13px;margin:0 8px 8px 0}
/* --- stats: chart cards --- */
.stat-charts{display:grid;grid-template-columns:repeat(4,1fr);gap:12px}
.chart-card{background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.14);border-radius:12px;padding:14px}
.chart-card svg{display:block;margin-top:8px;width:100%;height:36px}
.stat-num{font-size:28px;font-weight:800}
.stat-label{font-size:13px;color:#9AA5B5;margin-top:2px}
/* --- panels --- */
.panel{background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.14);border-radius:12px;padding:14px 16px;margin-top:14px}
.panel h3{margin:0 0 10px;font-size:15px}
.panel h2{margin:0 0 8px;font-size:15px}
.card{background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.14);border-radius:12px;padding:14px 16px}
/* --- users: compact rows with avatars --- */
.user-row{display:flex;align-items:center;gap:10px;padding:10px 0;border-bottom:1px solid rgba(255,255,255,.08)}
.user-row:last-child{border-bottom:0}
.avatar{width:40px;height:40px;border-radius:50%;background:linear-gradient(135deg,#ff5147,#b3000c);color:#fff;display:flex;align-items:center;justify-content:center;font-weight:800;flex-shrink:0}
.grow{flex:1;min-width:0}
.grow .muted{overflow-wrap:break-word}
/* Admin email wrap fix (2026-11-30): a user-row's trailing element used to
   refuse to shrink (flex min-width:auto), squeezing .grow to ~1 char wide
   so the email wrapped one character per line. "Last active" now lives
   inside .grow (same pattern as the Registered rows), and emails break
   only at @ / . via <wbr> (see escEmail), never mid-word. */
.user-email{overflow-wrap:break-word}
/* --- logins: small table --- */
table{width:100%;border-collapse:collapse;font-size:13px;table-layout:fixed}
th:nth-child(1),td:nth-child(1){width:22%}
th:nth-child(2),td:nth-child(2){width:46%;font-size:12px}
th:nth-child(3),td:nth-child(3){width:32%}
th{text-align:left;color:#9AA5B5;font-weight:600;padding:6px 8px;border-bottom:1px solid rgba(255,255,255,.14)}
td{padding:8px;border-bottom:1px solid rgba(255,255,255,.08);vertical-align:top;word-break:break-word}

</style>
</head>
<body>
<div class="wrap">
<div id="login" class="login-view">
<div class="login-card">
<img class="logo-img" src="data:image/png;base64,${LOGO_BASE64}" alt="Zayn Play logo">
<h3>Zayn Play Admin</h3>
<p class="muted">Sign in with the owner's email to view the dashboard.</p>
<label for="email">Email</label>
<input id="email" type="email" placeholder="zaynplayofficial@gmail.com" autocomplete="email">
<button class="btn-primary" id="sendBtn">Send Code</button>
<div id="otpBox" style="display:none">
<label for="code">Verification code</label>
<input id="code" type="text" inputmode="numeric" placeholder="6-digit code" maxlength="6">
<button class="btn-primary" id="verifyBtn">Show Stats</button>
</div>
<p id="loginMsg" class="muted"></p>
<p class="muted small">Only the owner's account can view this dashboard.</p>
</div>
</div>
<div id="stats" class="dash-shell" style="display:none">
<header class="dash-header">
<img class="logo-img" src="data:image/png;base64,${LOGO_BASE64}" alt="Zayn Play logo">
<span class="brand">Zayn Play Admin</span>
<span class="spacer"></span>
<button class="btn-glass" id="refreshBtn">Refresh</button>
<button class="btn-glass" id="signoutBtn">Sign out</button>
</header>
<div class="dash-body">
<div class="stat-charts">
<div class="chart-card"><div class="stat-num" id="totalUsers">—</div><div class="stat-label">Total Users</div><svg viewBox="0 0 100 36" aria-hidden="true"><rect x="0" y="23" width="9" height="11" rx="2" fill="#E8261C"/><rect x="14" y="15" width="9" height="19" rx="2" fill="#E8261C"/><rect x="28" y="19" width="9" height="15" rx="2" fill="#E8261C"/><rect x="42" y="8" width="9" height="26" rx="2" fill="#E8261C"/><rect x="56" y="12" width="9" height="22" rx="2" fill="#E8261C"/><rect x="70" y="4" width="9" height="30" rx="2" fill="#E8261C"/><rect x="84" y="8" width="9" height="26" rx="2" fill="#E8261C"/></svg></div>
<div class="chart-card"><div class="stat-num" id="signups24">—</div><div class="stat-label">New Signups (24h)</div><svg viewBox="0 0 100 36" aria-hidden="true"><rect x="0" y="22" width="9" height="12" rx="2" fill="#E8261C"/><rect x="14" y="16" width="9" height="18" rx="2" fill="#E8261C"/><rect x="28" y="16" width="9" height="18" rx="2" fill="#E8261C"/><rect x="42" y="10" width="9" height="24" rx="2" fill="#E8261C"/><rect x="56" y="16" width="9" height="18" rx="2" fill="#E8261C"/><rect x="70" y="4" width="9" height="30" rx="2" fill="#E8261C"/><rect x="84" y="10" width="9" height="24" rx="2" fill="#E8261C"/></svg></div>
<div class="chart-card"><div class="stat-num" id="logins24">—</div><div class="stat-label">Logins (24h)</div><svg viewBox="0 0 100 36" aria-hidden="true"><rect x="0" y="19" width="9" height="15" rx="2" fill="#E8261C"/><rect x="14" y="16" width="9" height="18" rx="2" fill="#E8261C"/><rect x="28" y="10" width="9" height="24" rx="2" fill="#E8261C"/><rect x="42" y="13" width="9" height="21" rx="2" fill="#E8261C"/><rect x="56" y="7" width="9" height="27" rx="2" fill="#E8261C"/><rect x="70" y="10" width="9" height="24" rx="2" fill="#E8261C"/><rect x="84" y="4" width="9" height="30" rx="2" fill="#E8261C"/></svg></div>
<div class="chart-card"><div class="stat-num" id="syncedUsers">—</div><div class="stat-label">Synced Users</div><svg viewBox="0 0 100 36" aria-hidden="true"><rect x="0" y="32" width="9" height="2" rx="2" fill="#E8261C"/><rect x="14" y="19" width="9" height="15" rx="2" fill="#E8261C"/><rect x="28" y="19" width="9" height="15" rx="2" fill="#E8261C"/><rect x="42" y="4" width="9" height="30" rx="2" fill="#E8261C"/><rect x="56" y="19" width="9" height="15" rx="2" fill="#E8261C"/><rect x="70" y="4" width="9" height="30" rx="2" fill="#E8261C"/><rect x="84" y="19" width="9" height="15" rx="2" fill="#E8261C"/></svg></div>
</div>
<div class="panel">
<h3>My Backup</h3>
<p class="muted" id="backupInfo">Loading…</p>
<button class="btn" id="backupDownloadBtn" style="display:none">Download My Backup</button>
</div>
<div class="panel">
<h3>Active Users</h3>
<div id="activeCounts"></div>
<div id="activeBody"></div>
</div>
<div class="panel users-list">
<h3>Registered Users</h3>
<div id="usersBody"></div>
</div>
<div class="panel logins-table">
<h3>Recent Logins</h3>
<table><thead><tr><th>Name</th><th>Email</th><th>Time</th></tr></thead><tbody id="loginsList"></tbody></table>
</div>
<p id="statsMsg" class="muted"></p>
</div>
</div>
</div>
<script>
var token = sessionStorage.getItem('zp_admin_token') || '';
var email = '';
function $(id){ return document.getElementById(id); }
function esc(s){ return String(s == null ? '' : s).replace(/[&<>"']/g, function(c){ return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]; }); }
/* Email for innerHTML: escaped like esc(), plus a <wbr> after every @ and .
   so a long address breaks at @ / . first instead of mid-word. Safe: esc()
   leaves no raw < > in the string, so the inserted <wbr> tags are the only
   markup. */
function escEmail(s){ return esc(s).replace(/([@.])/g, '$1<wbr>'); }
function fmt(ts){ if(!ts) return '—'; return new Date(ts*1000).toLocaleString(); }
function msg(id, text, bad){ var el = $(id); el.textContent = text; el.style.color = bad ? '#ff6b61' : '#9AA5B5'; }
function showStats(show){ $('login').style.display = show ? 'none' : 'flex'; $('stats').style.display = show ? 'block' : 'none'; }
async function post(path, body, auth){
  var h = {'Content-Type':'application/json'};
  if(auth) h['Authorization'] = 'Bearer ' + token;
  var r = await fetch(path, {method:'POST', headers:h, body: JSON.stringify(body)});
  var d = await r.json().catch(function(){ return {}; });
  return {ok: r.ok, status: r.status, data: d};
}
$('sendBtn').onclick = async function(){
  email = $('email').value.trim();
  if(!email){ msg('loginMsg','Enter your email.', true); return; }
  msg('loginMsg','Sending code…', false);
  var res = await post('/auth/otp/request', {email: email, purpose: 'login'});
  if(res.ok){ $('otpBox').style.display = 'block'; msg('loginMsg','Code sent — check your email.', false); }
  else { msg('loginMsg', res.data.message || res.data.error || 'Could not send the code.', true); }
};
$('verifyBtn').onclick = async function(){
  var code = $('code').value.trim();
  if(code.length !== 6){ msg('loginMsg','Enter the 6-digit code.', true); return; }
  var res = await post('/auth/otp/verify', {email: email, purpose: 'login', code: code});
  if(res.ok && res.data.token){ token = res.data.token; sessionStorage.setItem('zp_admin_token', token); loadStats(); }
  else { msg('loginMsg', res.data.message || res.data.error || 'Wrong code.', true); }
};
async function loadStats(){
  msg('statsMsg','Loading…', false);
  var r = await fetch('/admin/stats', {headers: {'Authorization': 'Bearer ' + token}});
  if(r.status === 401){ token=''; sessionStorage.removeItem('zp_admin_token'); showStats(false); msg('loginMsg','Please log in again.', true); return; }
  if(r.status === 403){ token=''; sessionStorage.removeItem('zp_admin_token'); showStats(false); msg('loginMsg','This account cannot view admin. Only the owner\u2019s account can view it.', true); return; }
  var d = await r.json();
  $('totalUsers').textContent = d.total_users;
  $('signups24').textContent = d.signups_24h;
  $('logins24').textContent = d.logins_24h;
  $('syncedUsers').textContent = d.synced_users + ' / ' + d.total_users;
  var dl = $('backupDownloadBtn');
  if(d.my_backup){ $('backupInfo').textContent = 'Last backup ' + fmt(d.my_backup.updated_at) + ' — ' + d.my_backup.size_bytes + ' bytes.'; dl.style.display = 'inline-block'; }
  else { $('backupInfo').textContent = 'No cloud backup yet.'; dl.style.display = 'none'; }
  var active = d.latest_users.map(function(u){
    var last = Math.max(u.last_login || 0, u.last_sync || 0);
    return {u: u, last: last};
  }).filter(function(a){ return a.last > 0; }).sort(function(a,b){ return b.last - a.last; });
  $('activeCounts').innerHTML = '<span class="chip">Today: <b>' + d.active_today + '</b></span> <span class="chip">7 days: <b>' + d.active_users_7d + '</b></span> <span class="chip">30 days: <b>' + d.active_users_30d + '</b></span>';
  var arows = '';
  active.forEach(function(a){
    arows += '<div class="user-row"><div class="avatar">' + esc(initial(a.u)) + '</div><div class="grow"><b>' + esc(a.u.name) + '</b><div class="muted user-email">' + escEmail(a.u.email) + '</div><div class="muted small">Last active ' + fmt(a.last) + '</div></div></div>';
  });
  $('activeBody').innerHTML = arows || '<p class="muted">No active users yet.</p>';
  var rows = '';
  d.latest_users.forEach(function(u){
    rows += '<div class="user-row"><div class="avatar">' + esc(initial(u)) + '</div>'
      + '<div class="grow"><b>' + esc(u.name) + '</b>' + (u.banned ? ' <span class="badge-banned">Banned</span>' : '') + '<div class="muted user-email">' + escEmail(u.email) + '</div>'
      + '<div class="muted small">' + esc(u.mobile_number) + ' &middot; ' + esc(u.sex) + ' &middot; Born ' + esc(u.birth_date) + '</div>'
      + '<div class="muted small">Signed up ' + fmt(u.created_at) + ' &middot; ' + (u.last_login ? 'Last login ' + fmt(u.last_login) : 'Never logged in') + ' &middot; ' + (u.last_sync ? 'Last sync ' + fmt(u.last_sync) : 'Not synced yet') + '</div></div>'
      + '<button class="' + (u.banned ? 'btn2' : 'btn-danger') + '" data-ban-email="' + esc(u.email) + '" data-ban-to="' + (u.banned ? 0 : 1) + '">' + (u.banned ? 'Unban' : 'Ban') + '</button></div>';
  });
  $('usersBody').innerHTML = rows || '<p class="muted">No users yet.</p>';
  var logs = '';
  d.recent_logins.forEach(function(l){ logs += '<tr><td>' + esc(l.name) + '</td><td class="user-email">' + escEmail(l.email) + '</td><td>' + fmt(l.created_at) + '</td></tr>'; });
  $('loginsList').innerHTML = logs || '<tr><td colspan="3">No logins yet.</td></tr>';
  showStats(true);
  msg('statsMsg','', false);
}
$('refreshBtn').onclick = loadStats;
$('signoutBtn').onclick = async function(){
  await post('/auth/signout', {}, true);
  token=''; sessionStorage.removeItem('zp_admin_token'); showStats(false);
};
function initial(u){ return ((u.name || u.email || '?').trim().charAt(0) || '?').toUpperCase(); }
async function authedPost(path, body){
  var h = {'Content-Type':'application/json', 'Authorization': 'Bearer ' + token};
  var r = await fetch(path, {method:'POST', headers:h, body: JSON.stringify(body)});
  var d = await r.json().catch(function(){ return {}; });
  return {ok: r.ok, status: r.status, data: d};
}
$('usersBody').addEventListener('click', async function(ev){
  var b = ev.target.closest('button'); if(!b || !b.hasAttribute('data-ban-email')) return;
  var em = b.getAttribute('data-ban-email');
  var to = Number(b.getAttribute('data-ban-to'));
  if(to === 1 && !window.confirm('Ban ' + em + '? They will be signed out everywhere and cannot log in again until unbanned.')) return;
  var res = await authedPost('/admin/user/ban', {email: em, banned: to});
  if(!res.ok) msg('statsMsg', res.data.message || res.data.error || 'Could not change it.', true);
  else loadStats();
});
$('backupDownloadBtn').onclick = async function(){
  var r = await fetch('/admin/my-backup', {headers: {'Authorization': 'Bearer ' + token}});
  if(!r.ok){ msg('statsMsg','Could not download the backup.', true); return; }
  var blob = await r.blob();
  var cd = r.headers.get('Content-Disposition') || '';
  var mm = /filename="([^"]+)"/.exec(cd);
  var a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = mm ? mm[1] : 'zaynplay-backup.json';
  document.body.appendChild(a); a.click(); a.remove();
};
if(token){ loadStats(); }
</script>
</body>
</html>`;
}

// ---------------------------------------------------------------------------
// Router
// ---------------------------------------------------------------------------

export default {
  async fetch(request, env, ctx) {
    try {
      const url = new URL(request.url);
      const path = url.pathname.replace(/\/+$/, "") || "/";
      const method = request.method.toUpperCase();

      if (method === "GET" && path === "/") {
        return jsonResponse(200, { ok: true, service: "zayn-play-api" });
      }
      // NOTE: `return await` (not bare `return`) on every handler — a bare
      // return of a rejected promise escapes this try/catch in an async
      // function, so a handler failure would surface as an unhandled
      // Worker exception instead of the 500 JSON below.
      if (method === "POST" && path === "/auth/otp/request") return await handleOtpRequest(request, env);
      if (method === "POST" && path === "/auth/otp/verify") return await handleOtpVerify(request, env);
      if (method === "POST" && path === "/auth/signout") return await handleSignout(request, env);
      if (method === "GET" && path === "/sync") return await handleSyncGet(request, env);
      if (method === "POST" && path === "/sync") return await handleSyncPost(request, env);
      if (method === "GET" && path === "/me") return await handleMe(request, env);
      if (method === "PATCH" && path === "/me") return await handleMePatch(request, env);
      if (method === "POST" && path === "/photo") return await handlePhoto(request, env);
      if (method === "GET" && path === "/admin") {
        return new Response(adminPageHtml(), {
          headers: { "Content-Type": "text/html; charset=utf-8" },
        });
      }
      if (method === "GET" && path === "/admin/stats") return await handleAdminStats(request, env);
      if (method === "POST" && path === "/admin/user/ban") return await handleAdminUserBan(request, env);
      if (method === "GET" && path === "/admin/my-backup") return await handleAdminMyBackup(request, env);

      return errorResponse(404, "not_found", "Route not found.");
    } catch (err) {
      // Never include request data, tokens or codes in an error message.
      return errorResponse(500, "internal", "Internal server error.");
    }
  },
};
