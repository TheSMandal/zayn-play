#!/usr/bin/env node
// Missing-poster audit guard (ZDK Serials screenshot 1000206826):
// titles present, posters grey. Live-proven: plugin posterUrl is
// a real absolute https jpg/png on a Cloudflare host that 403s
// non-browser requests; the loader had no cookie replay, no
// browser-identity fallback, dropped relative posters, rejected
// AVIF even where decodable, and never extracted an SVG-embedded
// raster. These checks pin the real-fallback fixes (same poster
// URL only, never fake/wrong art) and mirror the URL logic.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
const pi = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');
const ze = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const hvm = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const bvm = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const te = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
let pass = 0, fail = 0;
const check = (name, ok) => { if (ok) pass++; else { fail++; console.log('FAIL', name); } };

// --- JS mirror of normalizeUrl(url, base) ---
function normalizeUrl(url, base) {
  const u = url.trim().replace(/^["']+|["']+$/g, '')
    .split('&amp;').join('&').split(' ').join('%20');
  if (!u || u.toLowerCase() === 'null') return null;
  if (u.startsWith('//')) return 'https:' + u;
  if (u.startsWith('http://')) return 'https://' + u.slice(7);
  if (u.startsWith('https://') || u.startsWith('data:')) return u;
  if (!base || !base.startsWith('http')) return null;
  try {
    const r = new URL(u, base.endsWith('/') ? base : base + '/').toString();
    if (r.startsWith('https://')) return r;
    if (r.startsWith('http://')) return 'https://' + r.slice(7);
    return null;
  } catch { return null; }
}
const B = 'https://zdkserials.site';
check('absolute https kept',
  normalizeUrl('https://zdkserials.site/wp-content/uploads/2026/04/Kelvi-Kalam.jpg', B) ===
  'https://zdkserials.site/wp-content/uploads/2026/04/Kelvi-Kalam.jpg');
check('protocol-relative -> https',
  normalizeUrl('//cdn.example.com/x.jpg', B) === 'https://cdn.example.com/x.jpg');
check('http -> https',
  normalizeUrl('http://cdn.example.com/x.jpg', B) === 'https://cdn.example.com/x.jpg');
check('root-relative resolved vs mainUrl',
  normalizeUrl('/img/x.jpg', B) === 'https://zdkserials.site/img/x.jpg');
check('relative resolved vs mainUrl',
  normalizeUrl('img/x.jpg', B) === 'https://zdkserials.site/img/x.jpg');
check('relative without base stays null (no guess)',
  normalizeUrl('/img/x.jpg', null) === null && normalizeUrl('img/x.jpg', '') === null);
check('blank/null absent',
  normalizeUrl('', B) === null && normalizeUrl('null', B) === null &&
  normalizeUrl('NULL', B) === null && normalizeUrl('  ', B) === null);
check('html-escaped + spaces cleaned',
  normalizeUrl('https://a.b/x y.jpg?a=1&amp;b=2', B) ===
  'https://a.b/x%20y.jpg?a=1&b=2');
check('data uri kept',
  normalizeUrl('data:image/png;base64,AAAA', B) === 'data:image/png;base64,AAAA');

// --- JS mirror of embeddedRasterBytes ---
function embeddedRaster(svg) {
  const m = svg.match(/(?:href|xlink:href)\s*=\s*["']data:image\/[^"']*?;base64,([A-Za-z0-9+/=\s]+)["']/);
  return m ? m[1].replace(/\s/g, '') : null;
}
check('svg embedded raster extracted',
  embeddedRaster('<svg><image href="data:image/png;base64,iVBORw0KGgo="/></svg>') === 'iVBORw0KGgo=');
check('pure vector svg -> null (placeholder, no fake)',
  embeddedRaster('<svg><rect width="10" height="10"/></svg>') === null);

// --- Kotlin source pins ---
check('relative resolve vs Referer base in loader',
  pi.includes('refererBase(headers)') && pi.includes('normalizeUrl(url, refererBase(headers))'));
check('peek resolves relative too (first-frame paint)',
  pi.includes('normalizeUrl(url, refererBase(headers))') &&
  pi.includes('PosterLoader.peek(url, targetMaxPx, headers)'));
check('cookie capture/replay installed on poster client',
  pi.includes('.addInterceptor(cookieInterceptor)') &&
  pi.includes('posterCookies') && pi.includes('Cookie.parse(url, header)'));
check('provider Cookie header never replaced',
  pi.includes('existingNames') && pi.includes('only fill names it did not'));
check('blocked-code browser-identity retry, same URL, once',
  pi.includes('intArrayOf(401, 403, 406, 429, 503)') &&
  pi.includes('browserImageHeaders(headers, lastFetchUrl)'));
check('browser identity carries sec-fetch/sec-ch-ua',
  pi.includes('"Sec-Fetch-Dest", "image"') && pi.includes('"sec-ch-ua"'));
check('provider headers win in browser identity',
  pi.includes('fun putIfAbsent') && pi.includes('LinkedHashMap(headers)'));
check('AVIF gated on API 34 decoder',
  pi.includes('Build.VERSION.SDK_INT >= 34') &&
  pi.includes('type == "image/avif" && !avifDecodable'));
check('svg body downloads for embedded raster',
  pi.includes('embeddedRasterBytes(svgText)') &&
  pi.includes('embeddedRasterBytes(\n                    String(bytes, Charsets.UTF_8),'));
check('bounded late retry 6s, max 3',
  pi.includes('retryTick < 3') && pi.includes('6_000L'));
check('failure log host+code only',
  pi.includes('"fail host=${hostOf(url)} code=${outcome.httpCode}"'));
check('disk cache still image-only (no poisoned 7d entry)',
  pi.includes('type.startsWith("image/")') && pi.includes('type != "image/svg+xml"'));
check('mem/flight cache keys url@size (data: payloads digest-keyed)',
  pi.includes('private fun cacheKey(url: String, maxPx: Int): String =') &&
  pi.includes('"${cacheBase(url)}@$maxPx"') &&
  pi.includes('data:sha256:'));
check('DNS modes untouched by poster fix (Automatic/manual intact)',
  pi.includes('if (mode == 9) return SmartDns') && pi.includes('fun setDnsMode(mode: Int)'));
check('engine still resolves relative vs mainUrl at source',
  ze.includes('normalizePosterUrl(') && ze.includes('searchItemJson(item, api.mainUrl)'));
check('enrichment never overwrites a real poster',
  te.includes('poster = if (posterHealed) healedPoster else item.poster'));
check('home heal only fills blank poster',
  hvm.includes('poster = if (item.poster.isBlank() && h.poster.isNotBlank()) h.poster else item.poster'));
check('details only fills blank poster',
  bvm.includes('val poster = item.poster.ifBlank { cleanField(d, "poster") }'));
check('effective headers: provider Referer wins, mainUrl fills',
  pi.includes('fun HomeItem.effectivePosterHeaders()'));

console.log(`poster-missing-audit checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
