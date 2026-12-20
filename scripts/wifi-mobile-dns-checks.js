#!/usr/bin/env node
// WiFi-vs-mobile DNS audit: model of SmartDns network
// fingerprint/debounce/per-network learning/IPv6-family
// feedback + source checks. Constants parsed from Kotlin.
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const smart = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/SmartDns.kt');
const poster = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');
const req = read('app/src/main/java/com/lagradost/cloudstream3/network/RequestsHelper.kt');
const doh = read('app/src/main/java/com/lagradost/cloudstream3/network/DohProviders.kt');
const cloud = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynCloud.kt');
const cnc = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/CncTitleResolver.kt');
const player = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynPlayer.kt');
const manifest = read('app/src/main/AndroidManifest.xml');

let pass = 0, fail = 0;
const check = (n, ok) => { ok ? pass++ : (fail++, console.log('FAIL', n)); };
const num = (name) => {
  const m = smart.match(new RegExp('const val ' + name + ' = ([0-9_ *]+)L?\\n'));
  if (!m) throw new Error('missing const ' + name);
  return Function('return ' + m[1].replace(/_/g, ''))();
};
const FAMILY_TTL = num('FAMILY_PREF_TTL_MS');
const DEBOUNCE = num('NETWORK_DEBOUNCE_MS');
check('family pref 30min / debounce 800ms',
  FAMILY_TTL === 30 * 60000 && DEBOUNCE === 800);

// --- Fingerprint model (mirrors SmartDns.fingerprint) ---
function fingerprint({ transport, validated, dns, privateDns = '' }) {
  const hash = [...(dns.slice().sort().join(',') + '|' + privateDns)]
    .reduce((a, c) => (a * 31 + c.charCodeAt(0)) | 0, 0).toString(16);
  return `${transport}.${validated ? 1 : 0}.${hash}`;
}
const wifi = fingerprint({ transport: 'wifi', validated: true, dns: ['10.1.1.1'] });
const wifiPortal = fingerprint({ transport: 'wifi', validated: false, dns: ['10.1.1.1'] });
const cell = fingerprint({ transport: 'cell', validated: true, dns: ['8.8.8.8', '8.8.4.4'] });
const wifi2 = fingerprint({ transport: 'wifi', validated: true, dns: ['192.168.1.1'] });
check('wifi != mobile fingerprint', wifi !== cell);
check('portal pre/post validation differs', wifi !== wifiPortal);
check('different wifi DNS differs', wifi !== wifi2);
check('same network stable fingerprint',
  wifi === fingerprint({ transport: 'wifi', validated: true, dns: ['10.1.1.1'] }));

// --- Debounce/coalesce model ---
function simulateSwitches(events) {
  // events: [atMs, key]; apply settled key after DEBOUNCE quiet.
  let applied = events[0][1], generation = 0, pending = null, pendingAt = 0;
  const applies = [];
  for (const [at, key] of events.slice(1)) {
    if (pending && at - pendingAt >= DEBOUNCE && pending !== applied) {
      applied = pending; generation++; applies.push(applied);
    }
    pending = key === applied ? null : key;
    pendingAt = at;
  }
  if (pending && pending !== applied) {
    applied = pending; generation++; applies.push(applied);
  }
  return { applied, generation, applies };
}
let r = simulateSwitches([[0, wifi], [100, cell], [300, wifi]]);
check('handover flap = no churn', r.generation === 0 && r.applied === wifi);
r = simulateSwitches([[0, wifi], [100, cell]]);
check('settled switch applies once', r.generation === 1 && r.applied === cell);
r = simulateSwitches([[0, wifi], [100, 'none'], [400, cell]]);
check('offline gap coalesced', r.generation === 1 && r.applied === cell);
r = simulateSwitches([[0, wifi], [100, cell], [5000, wifi]]);
check('return trip applies again', r.generation === 2 && r.applied === wifi);

// --- Per-network incumbent isolation ---
const CANDIDATES = ['google', 'cloudflare', 'system', 'quad9',
  'adguard', 'dnswatch', 'dnssb', 'canadianshield'];
const incumbents = new Map(); // "<net>|<host>" -> candidate
const rotate = c => CANDIDATES[(CANDIDATES.indexOf(c) + 1) % CANDIDATES.length];
incumbents.set(`${wifi}|provider.example`, 'quad9');   // learned on Alliance WiFi
incumbents.set(`${cell}|provider.example`, 'google');  // learned on mobile
check('wifi incumbent retained on return',
  incumbents.get(`${wifi}|provider.example`) === 'quad9');
incumbents.set(`${wifi}|provider.example`,
  rotate(incumbents.get(`${wifi}|provider.example`)));
check('wifi rotation does not poison mobile',
  incumbents.get(`${cell}|provider.example`) === 'google' &&
  incumbents.get(`${wifi}|provider.example`) === 'adguard');
check('per-network keys in source',
  smart.includes('private fun hostKey(host: String) = "$networkKey|$host"') &&
  smart.includes('"$networkKey|$host|$candidate"'));

// --- Manual cache generation invalidation ---
let generation = 1, seen = -1; const cache = new Map();
function manualLookup(host) {
  if (generation !== seen) { seen = generation; cache.clear(); }
  if (!cache.has(host)) cache.set(host, 'resolved@gen' + generation);
  return cache.get(host);
}
check('manual cache fills', manualLookup('h') === 'resolved@gen1');
generation = 2; // network change
check('manual cache drops old-network answer',
  manualLookup('h') === 'resolved@gen2');
check('generation check in both manual caches',
  doh.includes('SmartDns.networkGeneration.get()') &&
  poster.includes('SmartDns.networkGeneration.get()'));

// --- IPv6 family two-stage feedback model ---
function feedback({ families, prefActive, ssl, pinned }) {
  if (!ssl && families.includes(4) && families.includes(6) && !prefActive)
    return 'ipv4-first';
  if (pinned) return 'evict-only';
  return 'rotate';
}
check('dual-stack connect fail -> ipv4-first, same resolver',
  feedback({ families: [6, 4], prefActive: false, ssl: false, pinned: false }) === 'ipv4-first');
check('ipv4-first already failed -> rotate resolver',
  feedback({ families: [4, 6], prefActive: true, ssl: false, pinned: false }) === 'rotate');
check('ssl failure -> rotate directly',
  feedback({ families: [6, 4], prefActive: false, ssl: true, pinned: false }) === 'rotate');
check('single-family -> rotate',
  feedback({ families: [4], prefActive: false, ssl: false, pinned: false }) === 'rotate');
check('pinned: family ordering allowed, rotation not',
  feedback({ families: [6, 4], prefActive: false, ssl: false, pinned: true }) === 'ipv4-first' &&
  feedback({ families: [4, 6], prefActive: true, ssl: false, pinned: true }) === 'evict-only');
check('family reorder keeps all addresses',
  smart.includes('return v4 + ips.filter { it !is Inet4Address }'));
check('ssl flag wired from both callers',
  req.includes('sslFailure = e is javax.net.ssl.SSLException') &&
  poster.includes('sslFailure = e is javax.net.ssl.SSLException'));

// --- Monitor + pool eviction wiring ---
check('default network callback registered',
  smart.includes('registerDefaultNetworkCallback') &&
  smart.includes('onLinkPropertiesChanged') &&
  smart.includes('NET_CAPABILITY_VALIDATED'));
check('permission + minSdk allow callback',
  manifest.includes('ACCESS_NETWORK_STATE') &&
  read('app/build.gradle.kts').includes('minSdk = 26'));
check('monitor runs in manual mode too',
  req.includes('SmartDns.init(context)\n    SmartDns.addNetworkChangeListener') &&
  poster.includes('SmartDns.init(context.applicationContext)\n        SmartDns.addNetworkChangeListener'));
check('pool evict listeners: engine/poster/title/cloud',
  req.includes('builtClients.values.forEach') &&
  poster.includes('client?.connectionPool?.evictAll()') &&
  cnc.includes('networkEvictListener') &&
  cloud.includes('networkEvictListener'));
check('title negative cache cleared on network change',
  cnc.includes('synchronized(negativeUntil) { negativeUntil.clear() }'));
check('short-lived state cleared, learned kept per network',
  smart.includes('answerCache.clear()') &&
  smart.includes('endpointDeadUntil.clear()') &&
  smart.includes('networkGeneration.incrementAndGet()'));

// --- DoH bootstrap: IPv4 literals only (v6 bootstrap
//     blackholed in owner evidence), bounded legs ---
const bootstrapIps = [...smart.matchAll(/listOf\("([0-9.]+)", "([0-9.]+)"\)/g)]
  .flatMap(m => [m[1], m[2]]);
check('smart bootstrap ipv4-only', bootstrapIps.length >= 14 &&
  bootstrapIps.every(ip => !ip.includes(':')));
check('no ipv6 bootstrap anywhere',
  !doh.includes('2606:4700') && !poster.includes('2606:4700') &&
  !smart.includes('4860:4860'));
check('okhttp 4.12 (no happy eyeballs basis)',
  read('app/build.gradle.kts').includes('okhttp:4.12.0'));

// --- Cronet/player path untouched by this audit ---
check('cronet player parity untouched',
  player.includes('CronetDataSource.Factory') &&
  player.includes('dns(okhttp3.Dns.SYSTEM)'));

// --- Manual exact + owner order still hold ---
check('manual modes exact wiring',
  req.includes('1 -> addGoogleDns()') && req.includes('6 -> addQuad9Dns()') &&
  poster.includes('if (mode == 9) return SmartDns'));
check('owner order intact',
  smart.includes('"google", "cloudflare", "system", "quad9"'));
check('version 2.10.3-test2/3003',
  read('app/build.gradle.kts').includes('versionCode = 3003'));

console.log(`wifi-mobile-dns checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
