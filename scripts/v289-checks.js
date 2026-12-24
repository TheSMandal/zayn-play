#!/usr/bin/env node
// v2.8.9 checks: static source assertions + pure-logic ports
// (Smart DNS scoring, CNC ott/poster rules, HLS variant parse,
// download quality ladder). Phone proof is separate.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
let pass = 0, fail = 0;
const check = (name, ok) => { if (ok) pass++; else { fail++; console.log('FAIL', name); } };

const te = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
const cnc = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/CncTitleResolver.kt');
const smart = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/SmartDns.kt');
const hvm = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const bvm = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const ze = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const killer = read('app/src/main/java/com/lagradost/cloudstream3/network/CloudflareKiller.kt');
const settings = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/SettingsScreens.kt');
const pvm = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');
const poster = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');

// A CNC titles
check('timeout after permit', te.indexOf('feedTitleSemaphore.withPermit') < te.indexOf('withTimeoutOrNull(timeoutMs)') || te.includes('Timeout starts AFTER the permits'));
check('visible lane 2', te.includes('feedTitleSemaphore = Semaphore(2)'));
check('background budget 25s', te.includes('ATTEMPT_TIMEOUT_MS = 25_000L'));
check('repo identity key', te.includes('${item.repoId}|${item.apiName.ifBlank { item.providerName }}|${item.url}'));
check('cnc resolver post.php', cnc.includes('tv.imgcdn.kim/newtv/post.php'));
check('cnc ott mapping hs studios', cnc.includes('n.contains("marvel")') && cnc.includes('n.contains("pixar")'));
check('home+browse wire resolver', hvm.includes('CncTitleResolver.titleFor(item, priority, force = true)') && bvm.includes('CncTitleResolver.titleFor(item, priority, force = true)'));
check('browse promotion', bvm.includes('titleEnricher.promoteVisible(priority)'));
check('heal from details success', bvm.includes('Heal from Details success'));
check('poster downsizing wired', poster.includes('CncTitleResolver.downsizedPoster(url)'));

// B Play
check('blank title repair', ze.includes('play title repaired from CNC backend'));
check('mirror one fresh-load fallback', ze.includes('Mirror gets ONE fresh-load fallback'));
check('background passthrough', ze.includes('Background collection keeps the same'));
check('recovery deadline covers re-resolve', ze.includes('The one fresh re-resolve gets its own full'));
check('warm per details', ze.includes('Warm is per-Details, not once per'));
check('killer never expires plugin clearance', killer.includes('ownSolvedHosts') && killer.includes('not solved by killer'));

// C Provider Test
check('stage budgets', ze.includes('withTimeout(120_000)') && ze.includes('searchContentItem(apiForCheck, feedProbe?.probeWord)'));
check('playable-only video', ze.includes('if (isPlausiblyPlayable(l))'));
check('verdicts', ze.includes('"PARTIAL"') && ze.includes('"UNKNOWN"') && ze.includes('needs_foreground'));
check('health only pass/fail', ze.includes('if (verdict == "PASS" || verdict == "FAIL")'));
check('test all ON grouped concurrency3', pvm.includes('if (!row.on) continue') && pvm.includes('Semaphore(3)') && pvm.includes('row.pluginName.ifBlank'));

// D Instant
check('details prefetch revived', !bvm.includes('detailsPrefetchJob?.cancel(); return'));
check('hero details prefetch removed (v2.11.4 bound)', !hvm.includes('state.heroItems.take(3) + rails.take(6)'));
check('freshness 15m', hvm.includes('FEED_FRESH_MS = 15L * 60L * 1000L'));
check('preload join on tap', hvm.includes('prefetchTargetKey != key'));

// E Smart DNS
check('automatic first row', settings.includes('listOf("automatic", "system"') && settings.includes('"Automatic", "None"'));
check('smart candidates 8', smart.includes('"canadianshield",') && smart.includes('CANDIDATES'));
check('cf pin system', smart.includes('isPinnedSystem'));
check('margin gate', smart.includes('MARGIN = 0.70') && smart.includes('DWELL_MS'));
check('default automatic (v2.9.0 owner)', settings.includes('default = "automatic"'));

// Download quality
check('hls variant expansion', ze.includes('appendHlsVariantOptions') && ze.includes('RESOLUTION='));
check('download honours variant', ze.includes('Honour the chosen quality inside an HLS'));
check('episode sheet', bvm.includes('openDownloadSheet(kind = "episode"'));
check('season sheet', bvm.includes('openDownloadSheet(kind = "season"'));
check('selection 0 unset', bvm.includes('q > 0 && opts.any'));

// Pure logic ports -------------------------------------------------
// Smart DNS scoring (mirror of SmartDnsScoring)
const MARGIN = 0.70, DWELL = 600000, COOLDOWN = 300000;
function shouldSwitch(inc, chal, now) {
  if (!chal || chal.samples < 3) return false;
  if (!inc) return true;
  if (now - inc.lastSwitchAtMs < DWELL) return false;
  if (now - chal.lastSwitchAtMs < COOLDOWN && chal.samples < 5) return false;
  return chal.ewmaMs < inc.ewmaMs * MARGIN;
}
check('smart: margin blocks small win', !shouldSwitch({ewmaMs:100,samples:9,lastSwitchAtMs:0},{ewmaMs:80,samples:9,lastSwitchAtMs:0}, 1000000));
check('smart: big win switches', shouldSwitch({ewmaMs:100,samples:9,lastSwitchAtMs:0},{ewmaMs:50,samples:9,lastSwitchAtMs:0}, 1000000));
check('smart: dwell blocks flap', !shouldSwitch({ewmaMs:100,samples:9,lastSwitchAtMs:900000},{ewmaMs:10,samples:9,lastSwitchAtMs:0}, 1000000));
check('smart: few samples no switch', !shouldSwitch({ewmaMs:100,samples:9,lastSwitchAtMs:0},{ewmaMs:10,samples:2,lastSwitchAtMs:0}, 1000000));

// CNC poster downsizing (mirror)
function downsizedPoster(url) {
  if (!url.includes('imgcdn.kim/')) return url;
  const m = url.match(/imgcdn\.kim\/poster\/v\/([A-Za-z0-9_-]+)\.jpg/);
  if (m) return /^\d+$/.test(m[1])
    ? url.replace('imgcdn.kim/poster/v/', 'imgcdn.kim/poster/341/')
    : url.replace('imgcdn.kim/poster/v/', 'imgcdn.kim/pv/341/');
  if (url.includes('imgcdn.kim/pv/v/')) return url.replace('imgcdn.kim/pv/v/', 'imgcdn.kim/pv/341/');
  if (/imgcdn\.kim\/hs\/v\/(?!166\/)([A-Za-z0-9_-]+)\.jpg/.test(url))
    return url.replace('imgcdn.kim/hs/v/', 'imgcdn.kim/hs/v/166/');
  return url;
}
check('poster nf numeric', downsizedPoster('https://imgcdn.kim/poster/v/81737430.jpg') === 'https://imgcdn.kim/poster/341/81737430.jpg');
check('poster pv id', downsizedPoster('https://imgcdn.kim/poster/v/0PQHT.jpg') === 'https://imgcdn.kim/pv/341/0PQHT.jpg');
check('poster pv/v', downsizedPoster('https://imgcdn.kim/pv/v/0PQHT.jpg') === 'https://imgcdn.kim/pv/341/0PQHT.jpg');
check('poster hs', downsizedPoster('https://imgcdn.kim/hs/v/1271.jpg') === 'https://imgcdn.kim/hs/v/166/1271.jpg');
check('poster hs already small', downsizedPoster('https://imgcdn.kim/hs/v/166/1271.jpg') === 'https://imgcdn.kim/hs/v/166/1271.jpg');
check('poster other untouched', downsizedPoster('https://example.com/a.jpg') === 'https://example.com/a.jpg');

// HLS variant parse + download ladder
const master = '#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=854x480\n480.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720\n720.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080\n1080.m3u8\n';
const heights = [...master.matchAll(/RESOLUTION=\d+x(\d+)/g)].map(m => +m[1])
  .filter(h => h >= 144 && h <= 4320).filter((v,i,a)=>a.indexOf(v)===i).sort((a,b)=>b-a);
check('hls heights 1080/720/480', JSON.stringify(heights) === '[1080,720,480]');
function pickVariant(variants, quality) {
  const withH = variants.filter(v => v.height > 0);
  if (quality <= 0 || !withH.length) return variants.reduce((a,b)=>a.bw<b.bw?a:b);
  const exact = withH.filter(v => v.height === quality);
  if (exact.length) return exact.reduce((a,b)=>a.bw>b.bw?a:b);
  const below = withH.filter(v => v.height <= quality);
  if (below.length) return below.sort((a,b)=>b.height-a.height||b.bw-a.bw)[0];
  return withH.sort((a,b)=>a.height-b.height||b.bw-a.bw)[0];
}
const variants = heights.map(h => ({height:h, bw:h*4000}));
check('ladder exact 480', pickVariant(variants,480).height === 480);
check('ladder exact 720', pickVariant(variants,720).height === 720);
check('ladder below', pickVariant(variants,900).height === 720);
check('ladder above', pickVariant(variants,360).height === 480);

console.log(`v289 checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
