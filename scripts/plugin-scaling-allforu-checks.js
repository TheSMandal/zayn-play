#!/usr/bin/env node
// Checks for GENERIC Donate/Telegram/Announcer popup
// suppression (every provider, PopupGuard) + plugin
// loading/update/boot scaling. Static source assertions PLUS
// a behavioural model of the dead-repo backoff and the
// popup-guard caller/fragment/content/intent decisions.
// Phone proof is separate.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
const pm = read('app/src/main/java/com/lagradost/cloudstream3/plugins/PluginManager.kt');
const rm = read('app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt');
const ca = read('app/src/main/java/com/lagradost/cloudstream3/CommonActivity.kt');
const pg = read('app/src/main/java/com/lagradost/cloudstream3/PopupGuard.kt');
const csa = read('app/src/main/java/com/lagradost/cloudstream3/CloudStreamApp.kt');
const ch = read('app/src/main/java/com/lagradost/api/ContextHelper_jvm.kt');
const ma = read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const ze = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
let pass = 0, fail = 0;
const check = (name, ok) => { if (ok) pass++; else { fail++; console.log('FAIL', name); } };

// ---- generic popup suppression (every provider) ----
check('caller signals generic', pg.includes('listOf("donat", "telegram", "announc", "allforu")') &&
  pg.includes('frame.className.contains(signal') && pg.includes('frame.methodName.contains(signal'));
check('CommonActivity gate generic', ca.includes('PopupGuard.isSuppressedCaller()') &&
  !ca.includes('startsWith("com.allforu."'));
check('toast gate', ca.includes('isSuppressedToastText'));
check('no MicroTV/HindiDrama-only gate', !pm.includes('setOf("microtv", "hindidrama")') &&
  !pm.includes('sanitizedContextPlugins') && !pm.includes('isAllForUCaller'));
check('sanitized load for all non-allowlist', pm.includes('PopupGuard.sanitizedLoadContext(context.applicationContext)') &&
  pm.includes('captchaActivityLoad'));
check('applicationContext is dummy, not real', pg.includes('override fun getApplicationContext(): Context = this') &&
  pg.includes('class SanitizedApplication') && pg.includes('class SanitizedLoadContext'));
check('lifecycle registration swallowed generic', pg.includes('registerActivityLifecycleCallbacks') &&
  pg.includes('suppressed Application lifecycle registration (generic popup guard)'));
check('base context terminating terminal', !pg.includes('getBaseContext(): Context = this') && pg.includes('SanitizedTerminalContext') && (pg.match(/getBaseContext\(\): Context = terminal/g)||[]).length>=2);
check('derived contexts re-wrapped', (pg.match(/createConfigurationContext/g) || []).length >= 2 &&
  (pg.match(/createDeviceProtectedStorageContext/g) || []).length >= 2);
check('telegram intents dropped', pg.includes('isSuppressedIntent') && pg.includes('host == "t.me"') &&
  pg.includes('override fun startActivity'));
check('CloudStreamApp.context sanitized', csa.includes('PopupGuard.sanitizedApplication(it)'));
check('ContextHelper getContext sanitized', ch.includes('PopupGuard.sanitizedApplication(it)'));
check('fragment name/tag backstop generic', ma.includes('isSuppressedFragmentName(f.javaClass.name, f.tag)') &&
  ma.includes('onFragmentAttached'));
check('fragment content backstop', ma.includes('isSuppressedDialogText') &&
  ma.includes('onFragmentStarted') && ma.includes('collectViewText'));
check('captcha content exempt', pg.includes('captchaExempt') && pg.includes('"cloudflare"'));
check('MLSBD captcha allowlist preserved', pm.includes('"mlsbd", "movielinkbd", "cinevood", "nepu"') &&
  pm.includes('own captcha solver allowlist'));
check('hard-cast retry preserved', pm.includes('pluginInstance.load(context)') &&
  !pm.includes('if (sanitizedLoad) throw e'));
check('donation starvation preserved', pm.includes('Donation suppression, prong 1 of 2'));

// ---- scaling bounds ----
check('download gate', pm.includes('pluginDownloadGate = Semaphore(4)') && pm.includes('pluginDownloadGate.withPermit'));
check('dex gate', pm.includes('pluginDexGate = Semaphore(4)') && pm.includes('pluginDexGate.withPermitTimeout'));
check('local load bounded', pm.includes('localLoadGate = Semaphore(4)'));
check('manifest fetch bounded', rm.includes('manifestFetchGate = Semaphore(4)') && rm.includes('pluginListFetchGate = Semaphore(6)'));
check('pluginLists gated', rm.includes('pluginListFetchGate.withPermit'));
check('sha memo by identity', rm.includes('shaMemo') && rm.includes('memo.size == sizeBefore && memo.mtime == mtimeBefore'));
check('init only new APIs', pm.includes('fun initNewApis') && pm.includes('initNewApis(filePath)') && !/^\s+APIHolder\.initAll\(\)/m.test(pm));
check('unchanged plugin record no rewrite', pm.includes('if (plugins.any { it == data }) return@withLock'));
check('sweep indexed once', ze.includes('apisBySourcePlugin') && ze.includes('orderIndexByKey') && ze.includes('storedByInternal'));
check('no hash without manifest hash', ze.includes('fileHash != null && file.exists()'));
check('alreadyCurrent once', ze.includes('val hashCurrent = alreadyCurrent(repo, p)'));

// ---- dead-repo backoff ----
check('no indefinite 120s drain', !ze.includes('drainPluginUpdatePending(120_000L)'));
check('backoff helper + cap', ze.includes('fun pluginUpdateDeadRetryDelayMs') && ze.includes('coerceAtMost(PLUGIN_AUTO_RETRY_MS)'));
check('streak persisted', ze.includes('deadRetryStreak') && ze.includes('savePluginAutoState(state)'));
check('streak reset on clean sweep', ze.includes('resetPluginUpdateDeadRetry()'));
check('pending preserved on dead', ze.includes('store.setPluginUpdatePending(sweepManual, sweepForce)'));

// ---- behavioural model: backoff sequence ----
function delayForStreak(streak) {
  return Math.min(120000 * 2 ** Math.min(streak - 1, 4), 30 * 60000);
}
check('model backoff 120s first', delayForStreak(1) === 120000);
check('model backoff doubles', delayForStreak(2) === 240000 && delayForStreak(3) === 480000 && delayForStreak(4) === 960000);
check('model backoff capped 30m', delayForStreak(5) === 1800000 && delayForStreak(50) === 1800000);

// ---- behavioural model: popup-guard decisions ----
// Mirrors PopupGuard.kt signal/content/intent logic.
const SIGNALS = ['donat', 'telegram', 'announc', 'allforu'];
const suppressedCaller = (frames) => frames.some(([cls, m]) =>
  SIGNALS.some((sig) => cls.toLowerCase().includes(sig) || m.toLowerCase().includes(sig)));
check('model CNC/Phisher/Raghav donation caller', suppressedCaller([['com.phisher98.donation.DonationManager', 'checkAndShow']]) &&
  suppressedCaller([['com.raghav.donation.DonationManager', 'waitForActivityAndShow']]));
check('model AllForU announcer caller', suppressedCaller([['com.allforu.Announcer', 'showOnHome']]));
check('model generic telegram/announce caller any package',
  suppressedCaller([['com.example.foo.TelegramPromo', 'show']]) &&
  suppressedCaller([['org.bar.utils.AnnouncementManager', 'init']]) &&
  suppressedCaller([['com.example.Provider', 'showDonateDialog']]));
check('model legit captcha/provider caller preserved',
  !suppressedCaller([['com.example.CaptchaSolver', 'waitForActivity']]) &&
  !suppressedCaller([['com.example.Provider', 'getMainPage'], ['com.example.Provider', 'loadLinks']]) &&
  !suppressedCaller([['com.lagradost.cloudstream3.network.CloudflareKiller', 'intercept']]));

const suppressedFragmentName = (cls, tag) =>
  SIGNALS.some((sig) => cls.toLowerCase().includes(sig) || (tag || '').toLowerCase().includes(sig));
check('model fragment name/tag', suppressedFragmentName('com.x.DonateDialogFragment', null) &&
  suppressedFragmentName('com.x.InfoFragment', 'telegram_join') &&
  !suppressedFragmentName('com.x.CaptchaDialogFragment', 'captcha'));

function suppressedDialogText(raw) {
  const t = raw.toLowerCase();
  if (!t.trim()) return false;
  if (['captcha', 'cloudflare', 'recaptcha', 'hcaptcha', 'turnstile',
    'verify you are human', 'are you human', 'security check'].some((x) => t.includes(x))) return false;
  if (t.includes('t.me/') || t.includes('telegram.me/')) return true;
  if (t.includes('telegram') && ['join', 'channel', 'group', 'follow', 'subscribe'].some((x) => t.includes(x))) return true;
  if (t.includes('donat') && ['support', 'please', 'help', 'keep', 'free', 'telegram', 'upi', 'pay', 'contribut'].some((x) => t.includes(x))) return true;
  if ((t.includes('donate') || t.includes('donation')) &&
    !['settings', 'quality', 'login', 'password', 'domain', 'search', 'subtitle', 'download'].some((x) => t.includes(x))) return true;
  return false;
}
check('model content telegram join popup', suppressedDialogText('Join our Telegram channel for updates'));
check('model content donate popup', suppressedDialogText('Support us Please donate to keep the app free'));
check('model content t.me popup', suppressedDialogText('Updates at t.me/example'));
check('model content captcha preserved', !suppressedDialogText('Cloudflare captcha Verify you are human') &&
  !suppressedDialogText('Enter captcha code'));
check('model content legit dialogs preserved',
  !suppressedDialogText('Select quality 1080p 720p') &&
  !suppressedDialogText('Provider settings Domain login password') &&
  !suppressedDialogText('Download subtitles Search'));

const suppressedIntentHost = (host, scheme) =>
  scheme === 'tg' || host === 't.me' || host.endsWith('.t.me') ||
  host === 'telegram.me' || host.endsWith('.telegram.me') ||
  host === 'telegram.org' || host.endsWith('.telegram.org');
check('model telegram intent hosts', suppressedIntentHost('t.me', 'https') &&
  suppressedIntentHost('telegram.org', 'https') && suppressedIntentHost('', 'tg') &&
  !suppressedIntentHost('example.com', 'https') && !suppressedIntentHost('youtube.com', 'https'));

console.log(`plugin-scaling-allforu: ${pass} pass, ${fail} fail`);
process.exit(fail ? 1 : 0);
