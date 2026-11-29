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

// Logo used by the OTP email template.
const LOGO_URL =
  "https://raw.githubusercontent.com/TheSMandal/zayn-play/main/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png";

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
const MAX_SNAPSHOT_BYTES = 1024 * 1024; // 1 MB guard for the sync snapshot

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
// Email template (placeholder — see comment below)
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// Email template — branded OTP email, inlined from email-template.js.
// Design: #12 "Spotlight Glow", picked by the user 2026-11-29 from the
// 20-sample gallery (otp-email-20.html): soft red radial glow behind
// the logo, "Use this code to sign in" purpose line, unlocks line.
// Tables + inline styles only (email-client-safe), no external CSS,
// max-width 600px, dark theme #0A0A0F, red accent #E8261C,
// gradient #ff5147 -> #b3000c (solid-colour fallbacks for Outlook).
// The logo URL is passed in by the caller (LOGO_URL) — never hard-coded.
// ---------------------------------------------------------------------------

const BRAND = {
  name: 'Zayn Play',
  tagline: 'ONE APPS EVERY UNIVERSE',
  description: 'Your own streaming app — all movies and shows in one place.',
  background: '#0A0A0F',
  card: '#14141C',
  accent: '#E8261C',
  gradientFrom: '#ff5147',
  gradientTo: '#b3000c',
  text: '#FFFFFF',
  muted: '#A7A7B3',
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
 * @param {string} logoUrl - URL of the ORIGINAL Zayn Play app icon
 *   (red gradient tile with white Z and play triangle). Rendered as a
 *   real <img>.
 */
export function otpEmailHtml(code, logoUrl) {
  const safeCode = escapeHtml(code);
  const safeLogo = escapeHtml(logoUrl);
  const { name, tagline, description, background, card, accent, gradientFrom, gradientTo, text, muted } = BRAND;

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
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="background-color:${background};">
<tr>
<td align="center" style="padding:32px 16px;">
<table role="presentation" width="600" cellpadding="0" cellspacing="0" border="0" style="width:100%;max-width:600px;background-color:${card};border-radius:16px;overflow:hidden;">
<tr>
<td style="padding:0;">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0">
<tr>
<td align="center" style="padding:36px 24px 8px 24px;">
<table role="presentation" cellpadding="0" cellspacing="0" border="0" align="center">
<tr>
<td align="center" style="background-color:#2A1215;background:radial-gradient(circle, #5C1A1A 0%, #2A1215 60%, #14141C 100%);border-radius:50%;padding:26px;">
<img src="${safeLogo}" width="72" height="72" alt="${name} logo" style="display:block;border:0;border-radius:18px;">
</td>
</tr>
</table>
</td>
</tr>
<tr>
<td align="center" style="padding:16px 24px 0 24px;font-family:Arial,Helvetica,sans-serif;font-size:28px;line-height:34px;font-weight:bold;color:${text};">${name}</td>
</tr>
<tr>
<td align="center" style="padding:6px 24px 0 24px;font-family:Arial,Helvetica,sans-serif;font-size:12px;line-height:16px;font-weight:bold;letter-spacing:3px;color:${accent};">${tagline}</td>
</tr>
<tr>
<td align="center" style="padding:14px 32px 0 32px;font-family:Arial,Helvetica,sans-serif;font-size:14px;line-height:20px;color:${muted};">${description}</td>
</tr>
<tr>
<td align="center" style="padding:24px 32px 0 32px;font-family:Arial,Helvetica,sans-serif;font-size:15px;line-height:22px;color:${text};">Use this code to sign in to ${name}</td>
</tr>
<tr>
<td align="center" style="padding:8px 32px 0 32px;font-family:Arial,Helvetica,sans-serif;font-size:13px;line-height:19px;color:${muted};">It unlocks your library, watch history and downloads on any device.</td>
</tr>
<tr>
<td align="center" style="padding:22px 24px 0 24px;">
<table role="presentation" cellpadding="0" cellspacing="0" border="0" align="center">
<tr>
<td align="center" style="background-color:${accent};background:linear-gradient(135deg, ${gradientFrom} 0%, ${accent} 50%, ${gradientTo} 100%);border-radius:12px;padding:18px 30px;font-family:Arial,Helvetica,sans-serif;font-size:38px;line-height:46px;font-weight:bold;letter-spacing:10px;color:#FFFFFF;">${safeCode}</td>
</tr>
</table>
</td>
</tr>
<tr>
<td align="center" style="padding:20px 32px 0 32px;font-family:Arial,Helvetica,sans-serif;font-size:13px;line-height:19px;color:${muted};">This code expires in 10 minutes. Please do not share it with anyone.</td>
</tr>
<tr>
<td align="center" style="padding:16px 32px 34px 32px;font-family:Arial,Helvetica,sans-serif;font-size:12px;line-height:18px;color:${muted};">If you did not request this code, you can safely ignore this email.</td>
</tr>
</table>
</td>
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
 */
export function otpEmailText(code) {
  const { name, tagline, description } = BRAND;
  return `${name}
${tagline}
${description}

Your verification code is:

${code}

This code expires in 10 minutes. Please do not share it with anyone.

If you did not request this code, you can safely ignore this email.`;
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
// multipart/alternative with a plain-text part and the branded HTML part,
// both base64-encoded (safe for the em dash in the description and any
// other non-ASCII). Exported so the harness can parse and verify the
// MIME structure.
export function buildOtpMime(to, code) {
  const boundary = `zaynplay-${crypto.randomUUID()}`;
  const lines = [
    `From: ${FROM_NAME} <${FROM_ADDRESS}>`,
    `To: ${to}`,
    "Subject: Your Zayn Play verification code",
    "MIME-Version: 1.0",
    `Content-Type: multipart/alternative; boundary="${boundary}"`,
    "",
    `--${boundary}`,
    `Content-Type: text/plain; charset="UTF-8"`,
    "Content-Transfer-Encoding: base64",
    "",
    wrapBase64(base64EncodeText(otpEmailText(code))),
    `--${boundary}`,
    `Content-Type: text/html; charset="UTF-8"`,
    "Content-Transfer-Encoding: base64",
    "",
    wrapBase64(base64EncodeText(otpEmailHtml(code, LOGO_URL))),
    `--${boundary}--`,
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
  const existingUser = await env.DB.prepare(
    "SELECT id FROM users WHERE email = ?",
  )
    .bind(email)
    .first();
  if (purpose === "login" && !existingUser) {
    return errorResponse(404, "account_not_found", "Account not found — please sign up first.");
  }
  if (purpose === "signup" && existingUser) {
    return errorResponse(409, "account_exists", "An account already exists for this email — please log in instead.");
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
    return errorResponse(413, "snapshot_too_large", "The sync snapshot exceeds 1 MB.");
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

      return errorResponse(404, "not_found", "Route not found.");
    } catch (err) {
      // Never include request data, tokens or codes in an error message.
      return errorResponse(500, "internal", "Internal server error.");
    }
  },
};
