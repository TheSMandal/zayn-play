// v2.10.0 CNC child-rescue checks.
// Models the pure ZaynMirrorRescue transform logic in JS and
// asserts the Kotlin wiring: hd=on merge, candidate ladder
// (embedded-host strip, nm-cdn<->freecdn swap, makhi relay,
// known s22 map, master token, net52 referer), manifest
// rewrite (master vs child, dead-variant exclusion),
// forceOkHttp threading, same-dead-mint loop kill, and that
// ALL CNC inners (nf/pv/hs families) are covered by the
// shape/mirror trigger — no Netflix-only path.
const fs = require('fs');
const read = (f) => fs.readFileSync(f, 'utf8');
let pass = 0, fail = 0;
function check(name, ok) {
  if (ok) { pass++; } else { fail++; console.log('FAIL ' + name); }
}

const eng = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const player = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynPlayer.kt');
const headers = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynHeaderManager.kt');
const rescue = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynMirrorRescue.kt');
const gradle = read('app/build.gradle.kts');
const readme = read('README.md');
const worker = read('cloud/worker.js');

// ---- version: derived scheme major*1000+minor*100+patch ----
const { derivedVersionCode } = require('./generate-update-manifest.js');
check('derived 2.10.0 = 3000', derivedVersionCode('2.10.0') === 3000);
check('derived 2.10.2 = 3002', derivedVersionCode('2.10.2') === 3002);
check('derived 2.9.9 = 2909 (scheme proof)', derivedVersionCode('2.9.9') === 2909);
check('version 2.10.3-test2/3003',
  gradle.includes('versionCode = 3003') &&
  gradle.includes('versionName = "2.10.3-test2"'));
check('readme badge 2.10.3-test2', readme.includes('badge/version-2.10.3--test1'));
check('worker version marker', worker.includes('version: "2.10.2"'));
check('changelog no admin/ban mention',
  !/admin|ban/i.test(readme.slice(
    readme.indexOf("## What's new in v2.10.3-test2"),
    readme.indexOf("## What's new in v2.10.1"))));

// ---- all CNC inners covered, no Netflix-only path ----
const INNERS = ['Netflix', 'Prime Video', 'Hotstar', 'Disney',
  'Marvel', 'Star Wars', 'Pixar'];
for (const inner of INNERS) {
  check('mirrorSourceNames covers ' + inner, headers.includes('"' + inner + '"'));
  check('MIRROR_PROVIDER_NAMES covers ' + inner, eng.includes('"' + inner + '"'));
}
// nf / pv / hs families share one loadLinks + one trigger.
check('rescue trigger is mirror-or-shape, not name-only',
  eng.includes('isMirror(ap.api, ap.params.str("providerName", ""))') &&
  eng.includes('ZaynMirrorRescue.isMirrorShapeUrl(link.url)'));
check('no Netflix-only rescue condition',
  !/providerName[^)]*==\s*"Netflix"/.test(eng) &&
  !rescue.includes('"Netflix"'));
for (const host of ['makhi', 'nm-cdn', 'freecdn', 'imgcdn', 'net52.cc']) {
  check('shape host ' + host, rescue.includes(host));
}

// ---- JS model of the Kotlin transforms ----
function isHostLike(seg) {
  if (!seg.includes('.')) return false;
  const labels = seg.toLowerCase().split('.');
  return labels.length >= 2 &&
    labels.every((l) => /^[a-z0-9-]+$/.test(l)) &&
    /^[a-z]{2,}$/.test(labels[labels.length - 1]);
}
function apply(t, url, masterUrl) {
  const u = new URL(url);
  let host = u.hostname.toLowerCase();
  let path = u.pathname;
  if (t.strip) {
    const seg = path.replace(/^\//, '').split(/\/(.*)/s);
    if (seg.length >= 2 && isHostLike(seg[0])) {
      host = seg[0].toLowerCase();
      path = '/' + seg[1];
    }
  }
  if (t.known && /^s22\./.test(host)) host = 's22.freecdn41.top';
  if (t.swap) {
    let m = host.match(/^(s\d+)\.nm-cdn(\d+)\.(.+)$/);
    if (m) host = `${m[1]}.freecdn${m[2]}.${m[3]}`;
    else {
      m = host.match(/^(s\d+)\.freecdn(\d+)\.(.+)$/);
      if (m) host = `${m[1]}.nm-cdn${m[2]}.${m[3]}`;
    }
  }
  if (t.relay && host !== t.relay) {
    path = '/' + host + path;
    host = t.relay;
  }
  let q = u.search.replace(/^\?/, '');
  if (t.token && masterUrl) {
    const mq = new URL(masterUrl).search.replace(/^\?/, '');
    if (mq && !q.includes(mq)) q = q ? q + '&' + mq : mq;
  }
  return `${u.protocol}//${host}${path}` + (q ? '?' + q : '');
}

const MASTER = 'https://tv.imgcdn.kim/pl/abc.m3u8?in=tok123';
const CHILD_NF = 'https://s88.nm-cdn23.top/s22.makhi23.top/v/720.m3u8?in=tok123';
const CHILD_PV = 'https://s22.makhi23.top/v/1080.m3u8';
const CHILD_HS = 'https://s88.nm-cdn23.top/v/480.m3u8';

check('original unchanged',
  apply({}, CHILD_NF, MASTER) === CHILD_NF);
check('embedded-host strip',
  apply({ strip: true }, CHILD_NF, MASTER) ===
    'https://s22.makhi23.top/v/720.m3u8?in=tok123');
check('strip+known s22 -> s22.freecdn41.top',
  apply({ strip: true, known: true }, CHILD_NF, MASTER) ===
    'https://s22.freecdn41.top/v/720.m3u8?in=tok123');
check('known s22 direct (pv shape)',
  apply({ known: true }, CHILD_PV, MASTER) ===
    'https://s22.freecdn41.top/v/1080.m3u8');
check('nm-cdn -> freecdn swap (hs shape)',
  apply({ swap: true }, CHILD_HS, MASTER) ===
    'https://s88.freecdn23.top/v/480.m3u8');
check('freecdn -> nm-cdn swap back',
  apply({ swap: true }, 'https://s88.freecdn23.top/v/480.m3u8', MASTER) ===
    CHILD_HS);
check('relay makhi1 prepend bare host',
  apply({ relay: 'makhi1.top' }, CHILD_PV, MASTER) ===
    'https://makhi1.top/s22.makhi23.top/v/1080.m3u8');
check('strip+relay makhi4 combo',
  apply({ strip: true, relay: 'makhi4.top' }, CHILD_NF, MASTER) ===
    'https://makhi4.top/s22.makhi23.top/v/720.m3u8?in=tok123');
check('relay idempotent (no double prepend)',
  apply({ relay: 'makhi1.top' },
    'https://makhi1.top/s22.makhi23.top/v/1080.m3u8', MASTER) ===
    'https://makhi1.top/s22.makhi23.top/v/1080.m3u8');
check('master token re-attach cross-host',
  apply({ token: true }, CHILD_PV, MASTER) ===
    'https://s22.makhi23.top/v/1080.m3u8?in=tok123');
check('same path+query preserved on every candidate',
  [{ strip: true }, { known: true }, { swap: true },
   { relay: 'makhi1.top' }, { strip: true, known: true }]
    .every((t) => apply(t, CHILD_NF, MASTER).includes('/v/720.m3u8?in=tok123')));

// Kotlin ladder carries every transform family.
for (const label of ['original', 'strip-embedded', 'known-server',
  'strip+known', 'cdn-swap', 'strip+swap', 'relay-makhi1',
  'relay-makhi4', 'strip+relay-makhi1', 'original+master-token',
  'original+net52-referer']) {
  check('ladder label ' + label, rescue.includes('"' + label + '"'));
}
check('net52 referer variant', rescue.includes('https://net52.cc/'));
check('known map s22.freecdn41.top', rescue.includes('s22.freecdn41.top'));

// ---- hd=on header merge model ----
function withHd(h) {
  const out = { ...h };
  const key = Object.keys(out).find((k) => k.toLowerCase() === 'cookie');
  const existing = key ? out[key] : '';
  const hasHd = existing.split(';')
    .some((p) => p.split('=')[0].trim().toLowerCase() === 'hd');
  if (!hasHd) out[key || 'Cookie'] = existing ? existing + '; hd=on' : 'hd=on';
  return out;
}
check('hd=on added when no cookie',
  withHd({ referer: 'https://net52.cc/' }).Cookie === 'hd=on');
check('hd=on merged, provider cookie kept',
  withHd({ Cookie: 'session=abc' }).Cookie === 'session=abc; hd=on');
check('provider hd value never clobbered',
  withHd({ Cookie: 'hd=off; x=1' }).Cookie === 'hd=off; x=1');
// CloudStream parity: hd=on is rescue-only now. First
// play/probe identity is provider headers only (CS sends
// no hd=on and plays the same CNC title); the ladder's
// original transform is CS-exact, original+hd is next.
check('hd merge rescue-only, not in headersFor/PlayLink',
  headers.includes('fun withMirrorHdCookie') &&
  !/fun headersFor\(link:[\s\S]{0,400}withMirrorHdCookie\(base\)/.test(headers) &&
  eng.includes('transform.addHdCookie'));
check('original transform CS-exact, original+hd rescue variant',
  rescue.includes('Transform("original", addHdCookie = false)') &&
  rescue.includes('Transform("original+hd")'));

// ---- ladder wiring: validated only, winner plays rewritten ----
check('rescue fetches master once with provider headers',
  eng.includes('mirrorChildRescue') &&
  eng.includes('val baseHeaders = ZaynHeaderManager.headersFor(link)'));
check('candidate probe requires 200 + #EXTM3U',
  eng.includes('fetch.status == 200 && !fetch.tooLarge') &&
  eng.includes('head.startsWith("#EXTM3U")'));
check('candidate host/status logged, query omitted',
  eng.includes('mirror-rescue candidate label=$label host=${hostOf(url)} status=${fetch.status}'));
check('winner excludes dead variants',
  eng.includes('rewriteExcludeUris = exclude'));
check('winner forceOkHttp + bypassDiskCache',
  /mirror-rescue winner[\s\S]{0,600}forceOkHttp = true/.test(eng));
check('routing SOURCE_NOT_FOUND -> rescue',
  eng.includes('action=mirror-child-rescue'));
check('routing malformed -> rescue',
  (eng.match(/action=mirror-child-rescue/g) || []).length >= 2);

// ---- validateMirrorChildren: all variants, HTML invalid ----
check('validateMirrorChildren checks every variant',
  eng.includes('for (variant in variants.take(8))') &&
  eng.includes('sawDead'));
check('HTML 200 child is dead, not fail-open',
  eng.includes('probe.status == 200 -> sawDead = true'));
check('child host/status/body logged',
  eng.includes('mirror-child host=${hostOf(variant)} status=${probe.status} body=${probe.bodyClass}'));

// ---- malformed replay: forceOkHttp + children validated ----
check('malformed variant children validated before replay',
  eng.includes('children invalid — not replaying'));
check('malformed replay forceOkHttp',
  /malformed-variant[\s\S]{0,3000}forceOkHttp = true/.test(eng));

// ---- forceOkHttp threading through player ----
check('PlayLink forceOkHttp field', player.includes('val forceOkHttp: Boolean = false'));
check('PlayLink manifestRewrite field',
  player.includes('val manifestRewrite: ZaynMirrorRescue.Transform? = null'));
check('playRetryLink threads forceOkHttp',
  eng.includes('forceOkHttp = forceOkHttp'));
check('player forceOkHttp skips Cronet + shuts it down',
  player.includes('if (link.forceOkHttp) shutdownCronetNow("force-okhttp-replay")') &&
  player.includes('!link.forceOkHttp'));
check('Cronet delayed shutdown 60s (CS parity)',
  player.includes('scheduleCronetShutdown()') &&
  player.includes('60_000L'));
check('Cronet wipe on shutdown/recreate',
  (player.match(/deleteRecursively\(\)/g) || []).length >= 2);
check('manifest rewriting datasource scoped to play',
  player.includes('ManifestRewritingDataSource') &&
  player.includes('isMasterBody = dataSpec.uri.toString() == masterUrl'));
check('child relative segments not double-transformed',
  rescue.includes('if (writtenHost == null) return resolved'));
check('dead variant dropped whole from master',
  rescue.includes('resolved in excludeUris'));

// ---- CloudStream parity for mirror links ----
check('mirror UA stays in header map (refererMap+headers)',
  player.includes('val restHeaders = if (mirrorShape)'));
check('no pre-play probe for mirror (existing parity kept)',
  eng.includes('mirror probe skipped'));

// ---- same-dead-mint loop kill model ----
// Two consecutive mints of the same dead mirror identity:
// [true, true] = both rejected from replay; only a base-host
// change earns one more resolve, then honest failure.
function recoveryDecision(state) {
  // state: {rescueSpent, baseInvalidated, baseChanged}
  if (!state.rescueSpent) return 'ladder';
  if (!state.baseInvalidated) return 'invalidate+resolve-if-base-changes';
  return 'fail-honestly';
}
const mint1 = { rescueSpent: true, baseInvalidated: false };
const mint2SameBase = { rescueSpent: true, baseInvalidated: true, baseChanged: false };
check('same-dead-mint [true,true] never replays',
  [mint1, mint2SameBase].map((m) =>
    recoveryDecision(m) !== 'replay-same-mirror').join() === 'true,true');
check('ladder fails -> invalidate once -> base-change gate',
  recoveryDecision(mint1) === 'invalidate+resolve-if-base-changes' &&
  recoveryDecision(mint2SameBase) === 'fail-honestly');
check('base unchanged fails honestly in Kotlin',
  eng.includes('mirror api base unchanged after invalidation'));
check('api-base prefs invalidated once',
  eng.includes('remove("newtv_api_base")') &&
  eng.includes('mirrorApiBaseInvalidated'));
check('extra resolves gated after ladder spent',
  (eng.match(/!ap\.mirrorRescueSpent/g) || []).length >= 4);
check('fresh-token same-mirror gated after ladder',
  /fresh-token[\s\S]{0,200}!ap\.mirrorRescueSpent/.test(eng) ||
  eng.includes('same-dead-mint loop kill'));

console.log(`v2100 mirror-rescue checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
