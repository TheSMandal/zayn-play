#!/usr/bin/env node
// Checks for GENERIC Donate/Telegram/Discord/Announcer/
// extension-promo popup suppression (every provider,
// PopupGuard) only (TEST-C: TEST-B guard + TheMoviesFlix
// DesiExtensionPopup broadening).
// Static source assertions PLUS a behavioural model of the
// popup-guard caller/fragment/content/intent decisions.
// Phone proof is separate.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
const pm = read('app/src/main/java/com/lagradost/cloudstream3/plugins/PluginManager.kt');
const ca = read('app/src/main/java/com/lagradost/cloudstream3/CommonActivity.kt');
const pg = read('app/src/main/java/com/lagradost/cloudstream3/PopupGuard.kt');
const csa = read('app/src/main/java/com/lagradost/cloudstream3/CloudStreamApp.kt');
const ch = read('app/src/main/java/com/lagradost/api/ContextHelper_jvm.kt');
const ma = read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
let pass = 0, fail = 0;
const check = (name, ok) => { if (ok) pass++; else { fail++; console.log('FAIL', name); } };

// ---- generic popup suppression (every provider) ----
check('caller signals generic', pg.includes('"discord", "extensionpopup"') &&
  pg.includes('frame.className.contains(signal') && pg.includes('frame.methodName.contains(signal'));
check('promo popup combination bounded', pg.includes('private fun isPromoPopupName') &&
  pg.includes('combinedLower.contains("community")') &&
  pg.includes('combinedLower.replace("report", "").contains("repo")'));
check('discord intent+toast signals', pg.includes('host == "discord.gg"') &&
  pg.includes('startsWith("/invite")') && pg.includes('t.contains("discord")'));
check('captcha exempt before discord rules',
  pg.indexOf('if (captchaExempt) return false') < pg.indexOf('discord.gg/'));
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

// Mirrors PopupGuard.kt signal/content/intent logic.
const SIGNALS = ['donat', 'telegram', 'announc', 'allforu', 'discord', 'extensionpopup'];
const promoPopupName = (combined) => {
  const popup = combined.includes('popup'), dialog = combined.includes('dialog');
  if (!popup && !dialog) return false;
  if (combined.includes('community') || combined.includes('promo') ||
      combined.includes('extension')) return true;
  return popup && combined.replace(/report/g, '').includes('repo');
};
const suppressedCaller = (frames) => frames.some(([cls, m]) =>
  SIGNALS.some((sig) => cls.toLowerCase().includes(sig) || m.toLowerCase().includes(sig)) ||
  promoPopupName((cls + '.' + m).toLowerCase()));
check('model CNC/Phisher/Raghav donation caller', suppressedCaller([['com.phisher98.donation.DonationManager', 'checkAndShow']]) &&
  suppressedCaller([['com.raghav.donation.DonationManager', 'waitForActivityAndShow']]));
check('model AllForU announcer caller', suppressedCaller([['com.allforu.Announcer', 'showOnHome']]));
check('model generic telegram/announce caller any package',
  suppressedCaller([['com.example.foo.TelegramPromo', 'show']]) &&
  suppressedCaller([['org.bar.utils.AnnouncementManager', 'init']]) &&
  suppressedCaller([['com.example.Provider', 'showDonateDialog']]));
check('model TheMoviesFlix DesiExtensionPopup caller',
  suppressedCaller([['com.Movieflix.DesiExtensionPopup', 'show'], ['com.Movieflix.Provider', 'getMainPage']]) &&
  suppressedCaller([['com.Movieflix.DesiExtensionPopup$1', 'run']]));
check('model discord + promo combination callers',
  suppressedCaller([['com.example.DiscordPromo', 'show']]) &&
  suppressedCaller([['com.example.RepoPopup', 'show']]) &&
  suppressedCaller([['com.example.CommunityDialog', 'show']]) &&
  suppressedCaller([['com.example.Promo', 'showDialog']]) &&
  suppressedCaller([['com.example.ExtensionDialog', 'show']]));
check('model dialog+repo and halves preserved',
  !suppressedCaller([['com.example.RepoDialog', 'show']]) &&
  !suppressedCaller([['com.example.ReportPopup', 'show']]) &&
  !suppressedCaller([['com.example.CaptchaDialog', 'show']]) &&
  !suppressedCaller([['com.example.SettingsDialog', 'show']]) &&
  !suppressedCaller([['com.example.ExtensionManager', 'load']]) &&
  !suppressedCaller([['com.example.CommunityProvider', 'getMainPage']]));
check('model legit captcha/provider caller preserved',
  !suppressedCaller([['com.example.CaptchaSolver', 'waitForActivity']]) &&
  !suppressedCaller([['com.example.Provider', 'getMainPage'], ['com.example.Provider', 'loadLinks']]) &&
  !suppressedCaller([['com.lagradost.cloudstream3.network.CloudflareKiller', 'intercept']]));

const suppressedFragmentName = (cls, tag) =>
  SIGNALS.some((sig) => cls.toLowerCase().includes(sig) || (tag || '').toLowerCase().includes(sig)) ||
  promoPopupName((cls + '.' + (tag || '')).toLowerCase());
check('model fragment name/tag', suppressedFragmentName('com.x.DonateDialogFragment', null) &&
  suppressedFragmentName('com.x.InfoFragment', 'telegram_join') &&
  suppressedFragmentName('com.x.DesiExtensionPopupFragment', null) &&
  suppressedFragmentName('com.x.PromoDialogFragment', null) &&
  !suppressedFragmentName('com.x.RepoDialogFragment', null) &&
  !suppressedFragmentName('com.x.CaptchaDialogFragment', 'captcha'));

function suppressedDialogText(raw) {
  const t = raw.toLowerCase();
  if (!t.trim()) return false;
  if (['captcha', 'cloudflare', 'recaptcha', 'hcaptcha', 'turnstile',
    'verify you are human', 'are you human', 'security check'].some((x) => t.includes(x))) return false;
  if (t.includes('t.me/') || t.includes('telegram.me/') ||
      t.includes('discord.gg/') || t.includes('discord.com/invite')) return true;
  if (t.includes('discord') && ['join', 'server', 'community', 'invite'].some((x) => t.includes(x))) return true;
  if (t.includes('join') && (t.includes('community') || t.replace(/report/g, '').includes('repo'))) return true;
  if (t.includes('maybe later') && ['join', 'community', 'discord', 'telegram', 'donat'].some((x) => t.includes(x))) return true;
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
check('model content discord/community popup',
  suppressedDialogText('Join our Discord server') &&
  suppressedDialogText('Discord community invite') &&
  suppressedDialogText('Join our community Maybe later') &&
  suppressedDialogText('Add our repo Join now Maybe later') &&
  suppressedDialogText('discord.gg/example'));
check('model content captcha exempt beats discord',
  !suppressedDialogText('Cloudflare captcha Join our Discord server'));
check('model content join/community halves preserved',
  !suppressedDialogText('Join the download queue') &&
  !suppressedDialogText('Community subtitles settings') &&
  !suppressedDialogText('Join and report a problem') &&
  !suppressedDialogText('Maybe later'));
check('model content legit dialogs preserved',
  !suppressedDialogText('Select quality 1080p 720p') &&
  !suppressedDialogText('Provider settings Domain login password') &&
  !suppressedDialogText('Download subtitles Search'));

const suppressedIntentHost = (host, scheme, path = '') =>
  scheme === 'tg' || host === 't.me' || host.endsWith('.t.me') ||
  host === 'telegram.me' || host.endsWith('.telegram.me') ||
  host === 'telegram.org' || host.endsWith('.telegram.org') ||
  host === 'discord.gg' || host.endsWith('.discord.gg') ||
  ((host === 'discord.com' || host.endsWith('.discord.com')) && path.startsWith('/invite'));
check('model telegram intent hosts', suppressedIntentHost('t.me', 'https') &&
  suppressedIntentHost('telegram.org', 'https') && suppressedIntentHost('', 'tg') &&
  !suppressedIntentHost('example.com', 'https') && !suppressedIntentHost('youtube.com', 'https'));
check('model discord intent hosts', suppressedIntentHost('discord.gg', 'https', '/x') &&
  suppressedIntentHost('discord.com', 'https', '/invite/x') &&
  suppressedIntentHost('www.discord.com', 'https', '/invite/x') &&
  !suppressedIntentHost('discord.com', 'https', '/channels/@me') &&
  !suppressedIntentHost('notdiscord.gg', 'https', '/x'));
const suppressedToast = (t) => ['donat', 'telegram', 'discord', 't.me/'].some((x) => t.toLowerCase().includes(x));
check('model toast discord', suppressedToast('Join our Discord') && !suppressedToast('Download complete'));


// ---- TEST-C isolation: nothing else from the combined TEST ----
check('no plugin gates/abandonment', !pm.includes('pluginDexGate') && !pm.includes('withPermitTimeout') && !pm.includes('isQuarantined'));
check('no SharedFeedCatalog', !require('fs').existsSync(path.join(root,'home-ui/src/main/java/app/netlify/zaynplay/ui/home/SharedFeedCatalog.kt')));
check('version testD2/3008', read('app/build.gradle.kts').includes('versionCode = 3008') && read('app/build.gradle.kts').includes('versionName = "2.10.3-testD2"'));

console.log(`popupguard: ${pass} pass, ${fail} fail`);
process.exit(fail ? 1 : 0);
