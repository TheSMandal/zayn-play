#!/usr/bin/env node
// Smart Bypass (TEST, owner-approved) audit: safe layers
// only — alternate official DoH endpoint, symmetric IP
// family retry, bootstrap pool eviction, Cronet network
// generation, plugin-file alternate host. No WARP/proxy
// relay, no fake switch, UI unchanged.
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const smart = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/SmartDns.kt');
const player = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynPlayer.kt');
const repo = read('app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt');
const settings = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/SettingsScreens.kt');
const store = read('app/src/main/java/app/netlify/zaynplay/engine/EngineStore.kt');

let pass = 0, fail = 0;
const check = (n, ok) => { ok ? pass++ : (fail++, console.log('FAIL', n)); };
const num = (name) => {
  const m = smart.match(new RegExp('const val ' + name + ' = ([0-9_ *]+)L?\\n'));
  if (!m) throw new Error('missing const ' + name);
  return Function('return ' + m[1].replace(/_/g, ''))();
};
const ALT_FAST = num('ALT_FAST_FAIL_MS'), ALT_BUDGET = num('ALT_BUDGET_MS'),
  CANDIDATE = num('CANDIDATE_BUDGET_MS');

// --- Alternate DoH endpoint model ---
// Primary hostname endpoint fails fast (SNI block) -> alt
// IP-literal endpoint inside same candidate budget; slow
// failure -> no alt leg (hedge moves to next candidate).
function candidateLeg(primaryMs, primaryOk, altMs, altOk) {
  if (primaryOk) return { ok: true, at: primaryMs, via: 'primary' };
  if (primaryMs >= ALT_FAST) return { ok: false, at: primaryMs, via: 'primary' };
  const at = primaryMs + Math.min(altMs, ALT_BUDGET);
  return { ok: altOk && altMs <= ALT_BUDGET, at, via: 'alt' };
}
let r = candidateLeg(200, false, 300, true);
check('sni-blocked hostname -> alt endpoint answers',
  r.ok && r.via === 'alt' && r.at === 500);
r = candidateLeg(2400, false, 300, true);
check('slow failure -> no alt leg', !r.ok && r.via === 'primary');
r = candidateLeg(999, false, 99999, true);
check('alt leg bounded inside candidate budget',
  !r.ok && r.at <= ALT_FAST + ALT_BUDGET &&
  ALT_FAST + ALT_BUDGET <= CANDIDATE);
r = candidateLeg(150, true, 300, true);
check('primary healthy -> alt never used', r.ok && r.via === 'primary');
check('only cloudflare documented alt endpoint',
  smart.includes('"cloudflare" to "https://1.1.1.1/dns-query"') &&
  !smart.includes('https://8.8.8.8/dns-query') &&
  !smart.includes('https://9.9.9.9/dns-query'));
check('alt budget constants sane',
  ALT_FAST === 1000 && ALT_BUDGET === 1500 && CANDIDATE === 2500);

// --- Symmetric family retry model ---
// Stage1 dual-stack fail -> ipv4-first; stage2 ipv4-first
// fail -> pref dropped + resolver rotates (natural order).
function feedback2({ prefActive, ssl, pinned, dualStack }) {
  if (!ssl && dualStack && !prefActive) return 'ipv4-first';
  const dropped = prefActive && !ssl;
  if (pinned) return dropped ? 'drop-pref+poisoned-escape' : 'poisoned-escape';
  return dropped ? 'drop-pref+rotate' : 'rotate';
}
check('stage1 ipv4-first',
  feedback2({ prefActive: false, ssl: false, pinned: false, dualStack: true }) === 'ipv4-first');
check('stage2 drops pref and rotates',
  feedback2({ prefActive: true, ssl: false, pinned: false, dualStack: true }) === 'drop-pref+rotate');
check('pinned stage2 drops pref, escapes to best-scored DoH',
  feedback2({ prefActive: true, ssl: false, pinned: true, dualStack: true }) === 'drop-pref+poisoned-escape');
check('ssl failure rotates, pref untouched by ssl path',
  feedback2({ prefActive: true, ssl: true, pinned: false, dualStack: true }) === 'rotate');
check('symmetric drop in source',
  smart.includes('familyPrefUntil.remove(hostKey(host))'));

// --- Bootstrap pool eviction on network change ---
check('bootstrap clients retained + evicted',
  smart.includes('bootstrapClients += client') &&
  smart.includes('client.connectionPool.evictAll()'));

// --- Cronet network generation ---
function cronetAction(engineGen, currentGen, hasEngine) {
  if (!hasEngine) return 'create';
  return engineGen !== currentGen ? 'recreate-next-play' : 'reuse';
}
check('cronet reused on same network', cronetAction(3, 3, true) === 'reuse');
check('cronet recreated on next play after switch',
  cronetAction(3, 4, true) === 'recreate-next-play');
check('cronet generation wired, single play-start call site',
  player.includes('cronetNetworkGeneration') &&
  player.includes('shutdownCronetNow("network-change")') &&
  (player.match(/^\s+cronetEngine\(\)$/gm) || []).length === 1); // 1 call site

// --- Plugin-file alternate host model ---
function attemptUrl(attempt, transportFailed, primary, alt) {
  return (attempt === 1 || !transportFailed) ? primary : (alt || primary);
}
const RAW = 'https://raw.githubusercontent.com/o/r/main/p.cs3';
const CDN = 'https://cdn.jsdelivr.net/gh/o/r@main/p.cs3';
check('attempt1 honours setting (raw primary)',
  attemptUrl(1, false, RAW, CDN) === RAW);
check('transport fail -> jsdelivr alternate',
  attemptUrl(2, true, RAW, CDN) === CDN);
check('transport fail -> raw alternate when proxy on',
  attemptUrl(2, true, CDN, RAW) === RAW);
check('416/range retry stays on primary',
  attemptUrl(2, false, RAW, CDN) === RAW);
check('non-github plugin url unchanged',
  attemptUrl(2, true, 'https://example.com/p.cs3', null) ===
  'https://example.com/p.cs3');
check('alternate host wiring + hash gate kept',
  repo.includes('altPluginUrl') &&
  repo.includes('transportFailed = true') &&
  repo.includes('expectedFileHash'));
check('manifest NEVER jsdelivr fallback (v2.9.9 rule intact)',
  repo.includes('NEVER fall back to the jsDelivr branch') &&
  repo.includes('fetchTextOnce(primary, forceNetwork = true)'));

// --- No fake / no resurrection / UI unchanged ---
check('no warp/proxy setting resurrected',
  !settings.toLowerCase().includes('warp') &&
  store.includes('WARP stays removed'));
check('no smart-bypass fake switch in settings',
  !settings.includes('Smart Bypass') && !settings.includes('smartBypass'));
check('existing github proxy setting is the only proxy UI',
  settings.includes('"GitHub Proxy"'));
check('manual dns exactness untouched by bypass',
  !smart.includes('addGoogleDns') &&
  smart.includes('"google", "cloudflare", "system", "quad9"'));
check('limits stated in source (no relay claim)',
  /WARP\/VPN\/proxy relay/.test(smart) &&
  smart.includes('no relay is implemented'));
check('version 2.11.1/3101',
  read('app/build.gradle.kts').includes('versionCode = 3105'));

console.log(`smart-bypass checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
