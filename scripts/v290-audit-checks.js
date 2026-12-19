#!/usr/bin/env node
// v2.9.0 whole-app audit F1-F19 + CNC + DNS checks:
// static source assertions + pure-logic ports. No compile /
// phone claim — those stay BLOCKED in the fix report.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
let pass = 0, fail = 0;
const check = (name, ok) => {
  if (ok) pass++; else { fail++; console.log('FAIL', name); }
};
const E = 'app/src/main/java/app/netlify/zaynplay/engine/';
const ze = read(E + 'ZaynEngine.kt');
const store = read(E + 'EngineStore.kt');
const backup = read(E + 'ZaynBackup.kt');
const cloud = read(E + 'ZaynCloud.kt');
const profiles = read(E + 'ZaynProfiles.kt');
const library = read(E + 'ZaynLibrary.kt');
const downloads = read(E + 'ZaynDownloads.kt');
const worker = read('cloud/worker.js');
const avm = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountViewModel.kt');
const cnc = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/CncTitleResolver.kt');
const smart = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/SmartDns.kt');
const te = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
const hvm = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const bvm = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const list = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/ListScreen.kt');
const poster = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');
const doh = read('app/src/main/java/com/lagradost/cloudstream3/network/DohProviders.kt');
const pvm = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');
const repoMgr = read('app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt');
const req = read('app/src/main/java/com/lagradost/cloudstream3/network/RequestsHelper.kt');
const pScreens = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersScreens.kt');
const readme = read('README.md');

// F1/F2 sync
check('F1 pull before push', avm.includes('pullFirst') && avm.includes('If-Match') || avm.includes('ifMatch'));
check('F1 worker etag', worker.includes('ETag') && worker.includes('sync_conflict'));
check('F1 worker stale guard', worker.includes('stale_snapshot'));
check('F1 worker invalid snapshot', worker.includes('invalid_snapshot'));
check('F2 settingsAt export', backup.includes('"settingsAt"'));
check('F2 settings stamp guard', ze.includes('settingsSkippedStale') && ze.includes('withoutSettingsStamp'));
check('F2 store stamps', store.includes('KEY_SETTINGS_AT') && store.includes('stampSettingChangedAt'));
// F4/F5
check('F4 empty snapshot guard', ze.includes('Empty result never overwrites'));
check('F4 empty manifest last-good', repoMgr.includes('last-good') || repoMgr.includes('lastGood'));
check('F5 known provider count', ze.includes('knownProviders'));
check('F5 unified on count', store.includes('providerOnCountsByRepo'));
// F6 profiles
check('F6 profile order LinkedHashMap', profiles.includes('LinkedHashMap'));
check('F6 corrupt quarantine', profiles.includes('profilesCorruptBackup'));
check('F6 bundle row merge', profiles.includes('mergeBundleRows'));
// F7 isolation
check('F7 isolate conflict half', ze.includes('A conflicting half is NOT same'));
check('F7 export fail closed', ze.includes('Fail closed: signed in with NO owner'));
check('F7 import both halves', ze.includes('Both halves must agree'));
check('F7 wipe stamps/tombstones', store.includes('KEY_CUSTOM_SITE_TOMBSTONES'));
// F8/F9 identity
check('F8 canonical content key', library.includes('canonicalContentKey') && library.includes('migrateIdentityKeys'));
check('F9 canonical download id', downloads.includes('canonicalDownloadId') && downloads.includes('migrateDownloadIds'));
check('F8/F9 import canonical', ze.includes('Canonical identity on import'));
// F10 icons
check('F10 snapshot metadata merge', ze.includes('must\n                        // not erase known snapshot metadata') || ze.includes('not erase known snapshot metadata'));
check('F10 icon repo-scoped', ze.includes('byRepoName') && ze.includes('Name-only only when unambiguous'));
// F11 admin scope
check('F11 set_provider repo scope', ze.includes('same-named provider\n                            // in a DIFFERENT repo does not') || ze.includes('DIFFERENT repo does not'));
check('F11 set_all off forget', ze.includes('forgetAdminRepo(email, scopeRid)') && ze.includes('clearAdminProviderConfig(email)'));
// F12 reorder
check('F12 home rollback', hvm.includes('roll the optimistic order'));
check('F12 providers push after write', pvm.includes('onSuccess') && pvm.includes('Account push only after'));
// F13 custom sites
check('F13 tombstone merge', ze.includes('mergeCustomSites(') && ze.includes('customSiteSig'));
check('F13 set diff tombstone', ze.includes('removed sites write tombstones'));
check('F13 export tombstones', backup.includes('customSiteTombstones'));
// F14 healed key
check('F14 migration V3', ze.includes('repoIdentityMigrationV3'));
check('F14 profile rekey wired', ze.includes('profiles.rekeyRepoId(oldId, newId)'));
check('F14 admin rekey wired', ze.includes('rekeyAdminAndTombstones(oldId, newId)'));
// F15 plugin identity
check('F15 alias map', ze.includes('providerKeyAliases'));
check('F15 ambiguous exact refuse', ze.includes('Ambiguous EXACT'));
check('F15 exact path segment', ze.includes("split('/').contains(folder)"));
// F16 rank dedupe
check('F16 link identity', ze.includes('linkIdentityKey') && ze.includes('audioFromName(link.name)'));
check('F16 no url-only dedupe', !ze.includes('distinctBy { it.url }') && !ze.includes('groupBy { it.url }'));
// F17 OTP/size
check('F17 otp retry-after', worker.includes('retry_after') && worker.includes('Retry-After'));
check('F17 snapshot size honest', worker.includes('size_bytes') && worker.includes('limit_bytes'));
check('F17 truncated body', cloud.includes('truncated'));
// F18 poll/health
check('F18 health timestamp', ze.includes('Health freshness'));
check('F18 poll retry', avm.includes('stopDownloadsPolling'));
// F19 http cache
check('F19 credential cache guard', req.includes('credentialCacheGuard'));

// CNC
check('CNC app dns client', cnc.includes('appDnsClient') && cnc.includes('PosterLoader.dnsForMode'));
// (v2.9.1 speed) Fallback chain kept, clients cached +
// duplicate legs deduped (see speed-checks.js).
check('CNC fallback chain', cnc.includes('"system" to systemClient') && cnc.includes('"smart" to smartClient') && cnc.includes('if (mode != 0)') && cnc.includes('if (mode != 9)'));
check('CNC negative 20s', cnc.includes('NEGATIVE_MS = 20_000L'));
check('CNC cheap lane 10', te.includes('cheapTitleSemaphore = Semaphore(10)'));
check('CNC cheap failure falls to Details load', !hvm.includes('isCheapTitleCard(item)) return item') && !bvm.includes('isCheapTitleCard(item)) return item'));
check('CNC browse viewport', bvm.includes('fun prioritizeVisibleTitles') && list.includes('prioritizeVisibleTitles(visibleBlank)'));

// DNS
check('DNS seed system', smart.includes('else -> "system"'));
check('DNS unpin imgcdn', !smart.includes('h == "imgcdn.kim"'));
check('DNS demote dead incumbent', smart.includes('demote at once') && smart.includes('switchIncumbent(host, candidate)'));
check('DNS broken switch gate', smart.includes('incumbentBroken'));
check('DNS answer cache 60s + clear', smart.includes('60_000L) return ips') && smart.includes('fun clearAnswerCache'));
check('DNS manual fallback', doh.includes('class FallbackDns') && poster.includes('Manual DoH bounded fallback'));
check('DNS cloudflare ipv4 bootstrap', !doh.includes('2606:4700') && !poster.includes('2606:4700'));
check('DNS cloud automatic wired', cloud.includes('9 -> {') && cloud.includes('dns(SmartDns)'));
check('DNS poster default automatic', poster.includes('dnsMode: Int = 9'));
check('DNS default automatic setting', store.includes('"dns" to "automatic"'));

// Repo list/detail: no visible repo link URL (owner amendment).
check('repo card no url text', !pScreens.includes('repo.url, color = pal.muted'));
check('repo detail no url subtitle', !pScreens.includes('repo?.url ?:'));
check('repo pending no typed link', !pScreens.includes('pending,\n                            color = pal.muted'));
check('repo detail counts subtitle', pScreens.includes('providersCount(bn, detailRows.size)'));
check('repo edit still prefilled internally', pvm.includes('editRepoInput = repo.url'));

// Leak audit (owner amendment): no plain owner/token/repo-link leak.
check('leak backup owner hashed', backup.includes('ownerIdHash') &&
  backup.includes('ownerEmailHash') && !backup.includes('.put("ownerEmail"'));
check('leak backup token absent', !backup.includes('.put("token"'));
check('leak repo log host only', ze.includes('resolvedHost=') &&
  !ze.includes('resolvedUrl=$url') && !ze.includes('url=$url id='));
check('leak worker sync auth scoped', worker.includes('async function handleSyncGet') &&
  worker.includes('WHERE user_id = ?') && worker.includes('requireAuth(request, env)'));
check('leak worker admin owner only', worker.includes('async function requireOwner') &&
  worker.includes('OWNER_EMAILS.has'));
check('leak readme no email', !/@gmail\.com/i.test(readme));
check('leak cache credential guard', req.includes('credentialCacheGuard') &&
  req.includes('Set-Cookie'));

// Pure logic: settings stamp guard
function settingsWins(localAt, incomingAt) {
  return !(localAt > 0 && incomingAt > 0 && localAt > incomingAt);
}
check('logic stale setting skipped', settingsWins(200, 100) === false);
check('logic fresh device takes', settingsWins(0, 100) === true);
check('logic newer incoming wins', settingsWins(100, 200) === true);
// Pure logic: SmartDns switch gate port
function shouldSwitch(inc, chal) {
  if (!chal || chal.samples < 1) return false;
  if (!inc) return true;
  const broken = inc.failures > 0 && inc.ewma >= 1000;
  const slow = inc.ewma >= 800;
  if (broken) return chal.ewma < inc.ewma;
  if (slow) return chal.samples >= 2 && chal.ewma < inc.ewma * 0.5;
  return chal.samples >= 3 && chal.ewma < inc.ewma * 0.7;
}
check('logic dead incumbent demoted', shouldSwitch(
  { ewma: 3000, failures: 2, samples: 3 },
  { ewma: 120, failures: 0, samples: 1 }) === true);
check('logic healthy incumbent kept', shouldSwitch(
  { ewma: 100, failures: 0, samples: 9 },
  { ewma: 90, failures: 0, samples: 9 }) === false);
// Pure logic: rank dedupe identity
function linkKey(l) {
  return [l.url, l.type, l.audio || '', l.referer,
    Object.entries(l.headers).sort().map(([k, v]) => k + '=' + v).join('&'),
    l.extractorData || '', (l.audioTracks || []).join(',')].join('|');
}
const base = { url: 'u', type: 'M3U8', referer: '', headers: {} };
check('logic audio variant survives',
  linkKey({ ...base, audio: 'hi' }) !== linkKey({ ...base, audio: 'en' }));
check('logic header variant survives',
  linkKey({ ...base, headers: { Referer: 'a' } }) !== linkKey(base));
check('logic exact dup dedupes', linkKey(base) === linkKey({ ...base }));
// Pure logic: custom site tombstone
function siteSurvives(tombAt, addedAt) { return !(tombAt > 0 && tombAt >= addedAt); }
check('logic deleted site stays deleted', siteSurvives(200, 100) === false);
check('logic re-added site wins', siteSurvives(200, 300) === true);

// Brace balance on edited Kotlin files (rough, strings ignored
// only where they cannot contain unbalanced braces in practice;
// this is a smoke check, not a compile).
for (const [name, src] of [['SmartDns', smart],
  ['CncTitleResolver', cnc], ['TitleEnrichment', te]]) {
  const open = (src.match(/\{/g) || []).length;
  const close = (src.match(/\}/g) || []).length;
  check('brace balance ' + name, Math.abs(open - close) <= 2);
}

console.log(`v290-audit-checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
