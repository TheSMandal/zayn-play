// Zayn Play Cloud — branded OTP email template.
// Design: #12 "Spotlight Glow", picked by the user 2026-11-29 from the
// 20-sample gallery (otp-email-20.html): soft red radial glow behind
// the logo, "Use this code to sign in" purpose line, unlocks line.
// ES module. The Worker passes the logo reference in (a "cid:..."
// Content-ID for the embedded attachment) — it is never hard-coded
// here, so the template works whichever way the logo is supplied.
// Email-client-safe: tables + inline styles only, no external CSS,
// max-width 600px, dark theme #0A0A0F, red accent #E8261C,
// gradient #ff5147 -> #b3000c (with solid-colour fallbacks for clients
// such as Outlook that do not render gradients).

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
 *   image is fetched), or an https:// URL. The ORIGINAL Zayn Play
 *   app icon (red gradient tile with white Z and play triangle).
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
 * @returns {string} Plain-text email body.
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
