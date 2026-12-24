#!/usr/bin/env node
// v2.11.4 player/account/i18n checks: source markers + behaviour models.
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
let pass = 0, fail = 0;
const check = (n, ok) => { ok ? pass++ : (fail++, console.log('FAIL', n)); };

const engine = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const store = read('app/src/main/java/app/netlify/zaynplay/engine/EngineStore.kt');
const profiles = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynProfiles.kt');
const worker = read('cloud/worker.js');
const poster = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');
const homeVm = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const browseVm = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const table = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/ZaynI18nTable.kt');
const accountVm = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountViewModel.kt');
const accountStrings = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountStrings.kt');

// ---- source markers ----
check('P2 DRM filtered from download pool', engine.includes('val downloadable = ranked.filter { it.link !is DrmExtractorLink }'));
check('P2 DRM checked before clone', engine.indexOf('if (picked.link is DrmExtractorLink)') < engine.indexOf('ExtractorLink(\n                source = picked.link.source'));
check('P3 links() subtitlesJson', engine.includes('.put("subtitles", subtitlesJson(resolved.subtitles)).put("partial", resolved.partial)'));
check('P3 live session stored subs', engine.includes('subtitlesJson(apLive.providerSubtitles)') && engine.includes('providerSubtitles = resolved.subtitles'));
check('P5 speed tier 2500', (engine.match(/>= 2500/g) || []).length >= 2);
check('N5 header hash mem key', poster.includes('headerSuffix(headers)') && poster.includes('fun clearAccountState()'));
check('N5 wipe clears poster state', store.includes('PosterLoader.clearAccountState()'));
check('H3 neighbour titles cap 24', homeVm.includes('.take(24)'));
check('H3 no details prefetch', !browseVm.includes('fun prefetchDetails') && !homeVm.includes('onFeedSettled?.invoke'));
check('A1 pin lockout persisted', profiles.includes('pinLockedUntil') && profiles.includes('pin_locked'));
check('A2 verified pins cleared', accountVm.includes('fun clearVerifiedPins()'));
check('OTP caps table', worker.includes('CREATE TABLE IF NOT EXISTS otp_send_caps') && worker.includes('OTP_MAX_GLOBAL_PER_DAY = 450'));
check('F7 coroutine-scoped suppression', store.includes('ThreadContextElement') && !store.includes('syncDirtySuppression.incrementAndGet'));
check('F10 sequence caps', engine.includes('asSequence().filter { mediaAllowed(it) }.take(500)') && engine.includes('take(5000'));
check('F22 array depth+1', (engine.match(/depth \+ 1\)\n/g) || []).length >= 3 && engine.includes('catch (e: Throwable)'));
check('F22 canonical depth cap', store.includes('depth > 64'));
check('i18n no duplicate keys', (() => {
  const keys = [...table.matchAll(/^\s+"((?:[^"\\]|\\.)*)" to arrayOf/gm)].map(m => m[1]);
  return keys.length === new Set(keys).size && keys.length >= 870;
})());
check('i18n missing rows added', table.includes('"Download failed — please try again" to') && table.includes('"Previous Episode" to'));
check('i18n server message not passed through', !accountStrings.includes('message.isNotBlank() -> message'));

// ---- model: audioFromName (P4) earliest word-boundary wins ----
const LANGS = [['english','en'],['hindi','hi'],['bengali','bn'],['bangla','bn'],['tamil','ta'],['telugu','te'],['malayalam','ml'],['marathi','mr'],['gujarati','gu'],['urdu','ur'],['kannada','kn'],['odia','or'],['punjabi','pa'],['japanese','ja'],['korean','ko'],['spanish','es'],['french','fr'],['german','de'],['portuguese','pt'],['russian','ru'],['arabic','ar'],['turkish','tr']];
function audioFromName(name) {
  const n = name.toLowerCase();
  if (/\b(dual|multi)[\s-]*audio\b/.test(n)) return null;
  let best = null, bestIdx = Infinity;
  for (const [w, c] of LANGS) {
    const m = new RegExp('\\b' + w + '\\b').exec(n);
    if (m && m.index < bestIdx) { bestIdx = m.index; best = c; }
  }
  return best;
}
check('audio Hindi English = hi', audioFromName('Hindi English 1080p') === 'hi');
check('audio English Hindi = en', audioFromName('English Hindi 1080p') === 'en');
check('audio Hindi + English = hi', audioFromName('Hindi + English') === 'hi');
check('audio dual = null', audioFromName('Dual Audio 720p') === null);
check('audio multi-audio = null', audioFromName('Multi-Audio WEB-DL') === null);
check('audio substring no match', audioFromName('Hindigiri English') === 'en');
check('audio none = null', audioFromName('Server 1 1080p') === null);
check('audio Bengali first = bn', audioFromName('Bengali English') === 'bn');

// ---- model: DRM download pick (P2) ----
function pickDownload(ranked, wantQ) {
  const pool = ranked.filter(r => !r.drm);
  if (!pool.length) return { error: 'drm' };
  if (wantQ === 'Auto') return { pick: pool[0] };
  const wantH = parseInt(wantQ, 10);
  const known = pool.filter(r => r.q > 0);
  return { pick: known.find(r => r.q === wantH)
    || known.filter(r => r.q < wantH).sort((a, b) => b.q - a.q)[0]
    || known.filter(r => r.q > wantH).sort((a, b) => a.q - b.q)[0]
    || pool[0] };
}
const mixed = [{ drm: true, q: 1080, id: 'drm1080' }, { drm: false, q: 720, id: 'plain720' }];
check('drm auto skips drm-first', pickDownload(mixed, 'Auto').pick.id === 'plain720');
check('drm quality 1080 falls to plain', pickDownload(mixed, '1080').pick.id === 'plain720');
check('drm only honest error', pickDownload([{ drm: true, q: 1080 }], 'Auto').error === 'drm');
check('drm explicit server drm-only error', pickDownload([{ drm: true, q: 720 }], '720').error === 'drm');

// ---- model: PIN delay (A1) 5 fails -> 30s doubling, cap 1800 ----
function pinDelaySec(fails) {
  if (fails < 5) return 0;
  return Math.min(30 << Math.min(fails - 5, 6), 1800);
}
check('pin 4 fails no lock', pinDelaySec(4) === 0);
check('pin 5 fails 30s', pinDelaySec(5) === 30);
check('pin 6 fails 60s', pinDelaySec(6) === 60);
check('pin 8 fails 240s', pinDelaySec(8) === 240);
check('pin cap 1800s', pinDelaySec(20) === 1800);

// ---- model: OTP daily caps ----
function otpCapClaim(count, storedDay, today, cap) {
  if (storedDay !== today) return { allowed: true, count: 1, day: today };
  if (count >= cap) return { allowed: false, count, day: today };
  return { allowed: true, count: count + 1, day: today };
}
check('otp cap new day resets', otpCapClaim(450, 1, 2, 450).allowed && otpCapClaim(450, 1, 2, 450).count === 1);
check('otp global cap blocks at 450', !otpCapClaim(450, 2, 2, 450).allowed);
check('otp ip cap blocks at 60', !otpCapClaim(60, 2, 2, 60).allowed);
check('otp under cap allowed', otpCapClaim(59, 2, 2, 60).count === 60);
check('otp global below gmail quota', 450 < 500);

// ---- model: JSON depth (F22) ----
function titleFromValue(v, depth) {
  if (Array.isArray(v)) {
    if (depth >= 4) return null;
    for (let i = 0; i < Math.min(v.length, 3); i++) {
      const f = titleFromValue(v[i], depth + 1);
      if (f) return f;
    }
    return null;
  }
  return typeof v === 'string' ? v : null;
}
let deep = 'x'; for (let i = 0; i < 10000; i++) deep = [deep];
check('json deep arrays capped, no overflow', titleFromValue(deep, 0) === null);
check('json shallow array found', titleFromValue([['Real Title']], 0) === 'Real Title');
function canonicalDepth(d) { return d > 64 ? 'null' : 'value'; }
check('canonical cap at 65', canonicalDepth(65) === 'null' && canonicalDepth(64) === 'value');

console.log(`v2114-player: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
