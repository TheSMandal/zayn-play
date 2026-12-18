// Zayn Play Cloud — branded OTP email template.
// Design 19 "Diagonal Split" layout (picked 2026-12-16) updated
// 2026-12-18 to the app OTP page UI with logo preview design 28
// "White Teal TV": exact white-tile logo on the black diagonal
// top, white bottom, OTP digit boxes with pink-red accents.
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
 *   app icon (design 28 "White Teal TV", owner pick 2026-12-18).
 * @returns {string} Complete HTML email document.
 */
export function otpEmailHtml(code, logoUrl) {
  const safeCode = escapeHtml(code);
  const safeLogo = escapeHtml(logoUrl);
  const { name } = BRAND;
  const font = FONT_STACK;
  const digits = String(code).split('').map(escapeHtml);
  const box = (d) => `<td align="center" valign="middle" width="47" height="58" bgcolor="#000000" style="background-color:#000000;border:2px solid #ff3b30;border-radius:14px;font-family:${font};font-size:28px;line-height:58px;font-weight:800;color:#ffffff;">${d}</td>`;
  const gap = `<td width="8" style="font-size:0;line-height:0;">&nbsp;</td>`;
  const otpRow = digits.length === 6
    ? box(digits[0]) + gap + box(digits[1]) + gap + box(digits[2])
      + `<td align="center" valign="middle" width="24" style="font-family:${font};font-size:28px;font-weight:800;color:#808080;">&ndash;</td>`
      + box(digits[3]) + gap + box(digits[4]) + gap + box(digits[5])
    : `<td align="center" bgcolor="#000000" style="background-color:#000000;border:2px solid #ff3b30;border-radius:14px;padding:18px 10px;font-family:${font};font-size:38px;font-weight:800;letter-spacing:0.28em;color:#ffffff;">${safeCode}</td>`;

  return `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta name="color-scheme" content="light only">
<meta name="supported-color-schemes" content="light">
<style>:root{color-scheme:light only;}</style>
<title>Your ${name} verification code</title>
</head>
<body bgcolor="#e8e8ec" style="margin:0;padding:0;background-color:#e8e8ec;-webkit-text-size-adjust:100%;-ms-text-size-adjust:100%;">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" bgcolor="#e8e8ec" style="background-color:#e8e8ec;">
<tr>
<td align="center" style="padding:22px 14px 24px 14px;">
<table role="presentation" width="560" cellpadding="0" cellspacing="0" border="0" bgcolor="#ffffff" style="width:100%;max-width:560px;background-color:#ffffff;border-radius:22px;overflow:hidden;">
<tr>
<td align="center" bgcolor="#000000" style="background-color:#000000;padding:40px 24px 16px 24px;text-align:center;">
<img src="${safeLogo}" width="132" height="132" alt="${name}" style="display:block;width:132px;height:132px;margin:0 auto;border:0;border-radius:39px;">
<div style="padding:18px 0 0 0;font-family:${font};font-size:26px;line-height:29px;font-weight:900;letter-spacing:0.26em;color:#ffffff;">ZAYN PLAY</div>
<div style="padding:10px 0 0 0;font-family:${font};font-size:12px;line-height:16px;font-weight:700;letter-spacing:0.34em;color:#ff8a5c;">WATCH ANYWHERE. ANYTIME.</div>
</td>
</tr>
<tr>
<td bgcolor="#ffffff" style="padding:0;font-size:0;line-height:0;background-color:#ffffff;">
<div style="height:49px;background-color:#ffffff;background-image:linear-gradient(to top right,#000000 49.5%,#ffffff 50.5%);"><img src="cid:zaynplay-diagonal" width="560" height="49" alt="" style="display:block;width:100%;height:49px;border:0;"></div>
</td>
</tr>
<tr>
<td align="center" bgcolor="#ffffff" style="background-color:#ffffff;padding:8px 24px 32px 24px;text-align:center;">
<div style="font-family:${font};font-size:32px;line-height:38px;font-weight:800;letter-spacing:-0.01em;color:#000000;">Your sign-in code</div>
<div style="padding:12px 0 0 0;font-family:${font};font-size:18px;line-height:1.6;color:#474747;">Enter this code in ${name} to sign in to your account.</div>
<table role="presentation" cellpadding="0" cellspacing="0" border="0" align="center" style="margin:24px auto 0 auto;">
<tr>${otpRow}</tr>
</table>
<table role="presentation" cellpadding="0" cellspacing="0" border="0" align="center" style="margin:28px auto 0 auto;"><tr><td align="center" style="border:1.5px solid #ff3b30;border-radius:999px;padding:8px 17px;font-family:${font};font-size:15px;line-height:19px;font-weight:800;letter-spacing:0.14em;color:#c81e1e;">EXPIRES IN 10 MINUTES</td></tr></table>
<div style="padding:18px 0 0 0;font-family:${font};font-size:15px;line-height:23px;color:#6b6b6b;">Never share this code with anyone. ${name} will never ask for it.</div>
<div style="padding:36px 0 0 0;font-family:${font};font-size:12px;line-height:16px;font-weight:800;letter-spacing:0.40em;color:#8c8c8c;">DESIGN BY SAMIM</div>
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
  const { name } = BRAND;
  return `${name}

Your login code is:

${code}

Use this code to sign in to your ${name} account.
This code expires in 10 minutes.

Never share this code with anyone.
(c) ${name}`;
}
