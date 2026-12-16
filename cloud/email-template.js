// Zayn Play Cloud — branded OTP email template.
// Design 3 "Dark Card" (black-and-white), picked by the user
// 2026-12-16 from the B&W preview gallery: near-black background,
// dark card, white OTP bar, no red anywhere.
// ES module. The Worker passes the logo reference in (a "cid:..."
// Content-ID for the embedded attachment) — it is never hard-coded
// here, so the template works whichever way the logo is supplied.
// Email-client-safe: tables + inline styles + bgcolor only, no
// external CSS, max-width 560px, strictly black/white/grey.

const FONT_STACK = "-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif";

const BRAND = {
  name: 'Zayn Play',
  background: '#0a0a0c',
  card: '#17171b',
  border: '#3d3d47',
  text: '#ffffff',
  lead: '#d9d9e1',
  muted: '#c9c9d2',
  footer: '#b8b8c1',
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
<img src="${safeLogo}" width="96" height="96" alt="${name}" style="display:block;margin:0 auto;border:0;border-radius:50%;">
</td>
</tr>
<tr>
<td align="center" style="padding:14px 0 0 0;text-align:center;font-family:${font};font-size:20px;line-height:24px;font-weight:800;letter-spacing:0.18em;color:${text};">ZAYN PLAY</td>
</tr>
<tr>
<td align="center" style="padding:18px 0 8px 0;text-align:center;font-family:${font};font-size:25px;line-height:30px;font-weight:800;color:${text};">Your login code</td>
</tr>
<tr>
<td align="center" style="text-align:center;font-family:${font};font-size:16px;line-height:1.6;color:${lead};">Use this code to sign in to your ${name} account.</td>
</tr>
<tr>
<td align="center" style="padding:22px 0 0 0;">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0">
<tr>
<td align="center" bgcolor="#ffffff" style="background-color:#ffffff;border-radius:16px;padding:20px 6px;padding-left:calc(6px + 0.28em);text-align:center;font-family:${font};font-size:38px;line-height:44px;font-weight:800;letter-spacing:0.28em;color:#000000;">${safeCode}</td>
</tr>
</table>
</td>
</tr>
<tr>
<td align="center" style="padding:16px 0 0 0;text-align:center;font-family:${font};font-size:15px;line-height:21px;color:${muted};">This code expires in <b style="color:${text};">10 minutes</b>.</td>
</tr>
</table>
</td>
</tr>
<tr>
<td align="center" style="padding:18px 0 0 0;text-align:center;font-family:${font};font-size:13px;line-height:1.65;color:${footer};">Never share this code with anyone.<br>&copy; ${name}</td>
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
