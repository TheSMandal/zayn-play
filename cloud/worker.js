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
// The logo is embedded as an inline attachment and referenced by
// Content-ID (cid:zaynplay-logo) — no remote image is fetched.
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
 * @param {string} logoUrl - Logo reference for the <img>: a "cid:..."
 *   Content-ID for the embedded attachment (preferred — no remote
 *   image is fetched), or an https:// URL. The current Zayn Play
 *   app icon (monochrome ZAYN wordmark, play triangle as the A).
 * @returns {string} Complete HTML email document.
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
