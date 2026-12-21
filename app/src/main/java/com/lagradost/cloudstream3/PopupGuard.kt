package com.lagradost.cloudstream3

import android.app.Application
import android.content.AttributionSource
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.ContextParams
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.view.Display
import app.netlify.zaynplay.engine.EngineLogger
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.Executor

/**
 * Generic Donate / Telegram / Discord / Announcer / promo
 * popup suppression for EVERY provider (owner order: not
 * only MicroTV/HindiDrama).
 *
 * Proven popup shapes this closes, for any plugin/package:
 *  1. Donation manager stores the load() Activity and later
 *     shows a DialogFragment (CNC) — load() is starved of the
 *     Activity (PluginManager) and the MainActivity fragment
 *     backstop dismisses by class/tag/content signals.
 *  2. Donation manager fetches CommonActivity.activity at show
 *     time (Phisher com.phisher98.donation, Raghav
 *     com.raghav.donation) — the CommonActivity stack gate
 *     withholds the Activity from donat/telegram/announc
 *     callers (class OR method name, any package).
 *  3. Announcer registers Application lifecycle callbacks from
 *     the load context's applicationContext and shows a
 *     Telegram/Donate AlertDialog on the lifecycle-delivered
 *     Activity (com.allforu.Announcer in MicroTV/HindiDrama) —
 *     every plugin now loads with [SanitizedLoadContext], and
 *     the other host context channels plugins read
 *     (CloudStreamApp.context, ContextHelper getContext())
 *     return the same sanitized Application, so lifecycle
 *     registration is swallowed no matter which channel or
 *     provider name the announcer uses.
 *  4. Extension promo popup fetches CommonActivity.activity
 *     from a Handler posted in getMainPage and shows a direct
 *     Dialog+WebView, no fragment (TheMoviesFlix
 *     com.Movieflix.DesiExtensionPopup): the old
 *     donat/telegram/announc/allforu signals never matched,
 *     so the Activity was handed over. extensionpopup/discord
 *     caller signals plus the bounded popup/dialog +
 *     community/repo/promo/extension combination (dialog+repo
 *     excluded) now withhold it at the same CommonActivity
 *     gate, before any Dialog can be built.
 *  5. Context unwrapping must TERMINATE. The previous
 *     sanitized contexts returned `this` from
 *     getBaseContext(), so every standard unwrap —
 *     CloudStreamApp's tailrec Context.getActivity()
 *     (`is Activity -> this; is ContextWrapper ->
 *     baseContext.getActivity(); else -> null`) and the same
 *     while-loop shape inside plugins — recursed on itself
 *     forever: a busy-spin inside load() that never returns,
 *     holding its boot/dex/file permits and deadlocking
 *     plugin loading. getBaseContext() now returns a
 *     [SanitizedTerminalContext]: NOT an Activity and NOT a
 *     ContextWrapper, so every unwrap reaches it in at most
 *     two steps and stops with null, while the terminal
 *     itself delegates to the real application context
 *     without exposing it (its applicationContext is the
 *     sanitized dummy, so lifecycle registration through it
 *     is still swallowed).
 *
 * What is deliberately preserved:
 *  - The captcha-solver allowlist in PluginManager (MLSBD &
 *    kin) still loads with the real Activity: its solver shows
 *    an AlertDialog from the stored load context and can never
 *    show on an application context.
 *  - Legitimate provider dialogs that fetch the Activity via
 *    CommonActivity (Cloudflare/captcha solvers, toasts,
 *    settings/domain pickers) keep getting it: only
 *    donat/telegram/discord/announc/allforu/extensionpopup
 *    or promo-popup-combination caller signals are withheld,
 *    and fragment content dismissal exempts
 *    captcha/cloudflare/verify text outright.
 *  - Registration / feed / search / details / loadLinks: the
 *    sanitized contexts delegate resources, prefs, files,
 *    package and system services to the real application
 *    context unchanged; only identity, lifecycle/component
 *    callback registration and suppressed intents differ.
 *    Derived contexts (configuration/display/device-protected/
 *    package/split/attribution/window) are re-wrapped the
 *    same way, so no create*Context call hands back the real
 *    Application either.
 *  - Hard-cast load() plugins (30 proven dexes, incl. 9 CNC):
 *    PluginManager's ClassCastException retry with the real
 *    context is preserved, so they still register; their
 *    donation fragments are caught by the backstop. Neither
 *    sanitized context is an Activity, so the hard cast
 *    still throws exactly as before.
 *
 * Known limits (no public Android API closes these):
 *  - A plugin that legitimately holds the real Activity
 *    (captcha allowlist, hard-cast retry) and shows a direct
 *    AlertDialog / startActivity from innocuously-named code
 *    cannot be intercepted; the fragment, CommonActivity,
 *    toast and sanitized-intent gates cover every other path.
 *  - Reflection escapes (ActivityThread.currentApplication,
 *    ContextWrapper.mBase) would bypass the sanitized
 *    contexts; that is not a proven announcer/donation path.
 *  - A BroadcastReceiver registered by non-suppressed code
 *    still receives the platform's receiver context in
 *    onReceive (wrapping the receiver would break goAsync);
 *    registration from a suppressed caller is dropped.
 */
object PopupGuard {

    /**
     * Caller signals for Donate/Telegram/Discord/Announcer/
     * extension-promo code, matched against class AND method
     * names on the calling stack, in any package:
     * DonationManager, showDonateDialog, TelegramPromo,
     * DiscordPromo, DesiExtensionPopup, Announcer,
     * AnnouncementManager, com.allforu.* all match;
     * provider/feed/search/details/loadLinks/captcha code
     * does not.
     */
    private val callerSignals = listOf(
        "donat", "telegram", "announc", "allforu",
        "discord", "extensionpopup",
    )

    /**
     * Bounded promo-popup combination, per frame (class +
     * method together): popup/dialog together with
     * community/repo/promo/extension — RepoPopup,
     * CommunityDialog, PromoDialog, showExtensionPopup all
     * match. dialog+repo is deliberately excluded (a repo
     * picker/manager dialog is legitimate provider UI), and
     * neither half alone matches, so CaptchaDialog,
     * SettingsDialog, DomainDialog and plain extension/
     * community/repo code keep the Activity.
     */
    private fun isPromoPopupName(combinedLower: String): Boolean {
        val popup = combinedLower.contains("popup")
        val dialog = combinedLower.contains("dialog")
        if (!popup && !dialog) return false
        if (combinedLower.contains("community") ||
            combinedLower.contains("promo") ||
            combinedLower.contains("extension")
        ) {
            return true
        }
        // "report" is not "repo": ReportPopup stays legitimate.
        return popup && combinedLower.replace("report", "").contains("repo")
    }

    fun isSuppressedCaller(
        stack: Array<StackTraceElement> = Thread.currentThread().stackTrace,
    ): Boolean = stack.any { frame ->
        callerSignals.any { signal ->
            frame.className.contains(signal, ignoreCase = true) ||
                frame.methodName.contains(signal, ignoreCase = true)
        } || isPromoPopupName(
            (frame.className + "." + frame.methodName).lowercase(),
        )
    }

    /** Fragment class-name / tag signal (pre-show dismissal). */
    fun isSuppressedFragmentName(className: String, tag: String?): Boolean =
        callerSignals.any { signal ->
            className.contains(signal, ignoreCase = true) ||
                (tag?.contains(signal, ignoreCase = true) == true)
        } || isPromoPopupName(
            (className + "." + (tag ?: "")).lowercase(),
        )

    /**
     * Intent signal: Telegram links (t.me / telegram.me /
     * telegram.org / tg: scheme) and Discord invite links
     * (discord.gg, discord.com/invite) are dropped from
     * sanitized contexts whoever sends them; a suppressed
     * caller loses every startActivity/sendBroadcast.
     * Legitimate external intents (browser, external player,
     * share, non-invite discord.com pages) pass through.
     */
    fun isSuppressedIntent(intent: Intent?): Boolean {
        if (isSuppressedCaller()) return true
        val data = intent?.data ?: return false
        if (data.scheme.equals("tg", ignoreCase = true)) return true
        val host = data.host?.lowercase() ?: return false
        if (host == "discord.gg" || host.endsWith(".discord.gg")) return true
        if ((host == "discord.com" || host.endsWith(".discord.com")) &&
            data.path?.lowercase()?.startsWith("/invite") == true
        ) {
            return true
        }
        return host == "t.me" || host.endsWith(".t.me") ||
            host == "telegram.me" || host.endsWith(".telegram.me") ||
            host == "telegram.org" || host.endsWith(".telegram.org")
    }

    /** Toast text signal (CommonActivity.showToast gate). */
    fun isSuppressedToastText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val t = text.lowercase()
        return t.contains("donat") || t.contains("telegram") ||
            t.contains("discord") || t.contains("t.me/")
    }

    /**
     * Dialog-content decision for the fragment backstop: true
     * only for a Donate/Telegram/Discord/community popup
     * shape. Captcha /
     * Cloudflare / verify text is exempt outright so a
     * legitimate solver dialog is never dismissed, even if it
     * also mentions a support channel.
     */
    fun isSuppressedDialogText(rawText: String): Boolean {
        val t = rawText.lowercase()
        if (t.isBlank()) return false
        val captchaExempt = listOf(
            "captcha", "cloudflare", "recaptcha", "hcaptcha",
            "turnstile", "verify you are human", "are you human",
            "security check",
        ).any { t.contains(it) }
        if (captchaExempt) return false
        if (t.contains("t.me/") || t.contains("telegram.me/") ||
            t.contains("discord.gg/") || t.contains("discord.com/invite")
        ) {
            return true
        }
        if (t.contains("discord") &&
            listOf("join", "server", "community", "invite")
                .any { t.contains(it) }
        ) {
            return true
        }
        // Bounded join shape: "join" only with community/repo
        // (join alone, or a community/repo mention alone, is
        // legitimate dialog vocabulary).
        if (t.contains("join") &&
            (t.contains("community") ||
                t.replace("report", "").contains("repo"))
        ) {
            return true
        }
        // "Maybe later" is the promo-popup dismiss button; it
        // only suppresses together with a promo channel term.
        if (t.contains("maybe later") &&
            listOf("join", "community", "discord", "telegram", "donat")
                .any { t.contains(it) }
        ) {
            return true
        }
        if (t.contains("telegram") &&
            listOf("join", "channel", "group", "follow", "subscribe")
                .any { t.contains(it) }
        ) {
            return true
        }
        if (t.contains("donat") &&
            listOf(
                "support", "please", "help", "keep", "free",
                "telegram", "upi", "pay", "contribut",
            ).any { t.contains(it) }
        ) {
            return true
        }
        // Bare "Donate" / "Donation" title with no other
        // legitimate-dialog vocabulary is a donation popup.
        if ((t.contains("donate") || t.contains("donation")) &&
            listOf(
                "settings", "quality", "login", "password",
                "domain", "search", "subtitle", "download",
            ).none { t.contains(it) }
        ) {
            return true
        }
        return false
    }

    // One sanitized Application per real application context,
    // so identity is stable across load(), CloudStreamApp
    // .context and ContextHelper getContext() (plugins that
    // compare/store contexts see one object, as today).
    @Volatile
    private var cachedBase: Context? = null

    @Volatile
    private var cachedApp: SanitizedApplication? = null

    fun sanitizedApplication(base: Context): SanitizedApplication {
        // Already sanitized: never nest a dummy inside a dummy
        // (nesting would also thrash the one-entry cache and
        // break identity for the real application context).
        when (base) {
            is SanitizedApplication -> return base
            is SanitizedLoadContext -> return base.sanitizedApp
            is SanitizedTerminalContext -> return base.sanitizedApplication
        }
        val appBase = base.applicationContext ?: base
        if (appBase is SanitizedApplication) return appBase
        cachedApp?.let { if (cachedBase === appBase) return it }
        return synchronized(this) {
            cachedApp?.takeIf { cachedBase === appBase } ?: run {
                val created = SanitizedApplication(appBase)
                cachedBase = appBase
                cachedApp = created
                created
            }
        }
    }

    fun sanitizedLoadContext(base: Context): Context =
        if (base is SanitizedLoadContext) {
            base
        } else {
            SanitizedLoadContext(base.applicationContext ?: base)
        }

    /** startActivities gate: drop suppressed intents, keep the rest. */
    internal fun unsuppressedIntents(intents: Array<Intent>): Array<Intent> =
        intents.filterNot { isSuppressedIntent(it) }.toTypedArray()
}

/**
 * Delegating dummy Application: every Context operation goes
 * to the real application context except identity
 * (getApplicationContext returns this; getBaseContext returns
 * the terminating [SanitizedTerminalContext], so the real
 * Application cannot be unwrapped AND unwrapping stops),
 * lifecycle/component callback registration (swallowed — the
 * announcer activity-steal mechanism, for every provider),
 * and suppressed startActivity/sendBroadcast/service/receiver
 * calls. `(context.applicationContext as Application)` still
 * succeeds, so load()/registration never aborts on the cast.
 */
class SanitizedApplication(base: Context) : Application() {

    /**
     * The non-Activity, non-ContextWrapper end of every unwrap
     * chain starting at this dummy. Delegates to the same real
     * application context; its applicationContext is this
     * dummy, so it leaks neither the real Application nor its
     * lifecycle.
     */
    val terminalContext: SanitizedTerminalContext =
        SanitizedTerminalContext(base) { this }

    init {
        super.attachBaseContext(base)
    }

    override fun getApplicationContext(): Context = this

    override fun getBaseContext(): Context = terminalContext

    // Swallowed for every caller: registering on the dummy
    // would never fire anyway; making it explicit keeps any
    // announcer/donation lifecycle hook dead even if it keeps
    // the reference. Host code uses the real context directly
    // and never registers here (audited: no host caller).
    override fun registerActivityLifecycleCallbacks(
        callback: ActivityLifecycleCallbacks,
    ) {
        EngineLogger.log(
            "load",
            "suppressed Application lifecycle registration (generic popup guard)",
        )
    }

    override fun unregisterActivityLifecycleCallbacks(
        callback: ActivityLifecycleCallbacks,
    ) {
    }

    override fun registerComponentCallbacks(callback: ComponentCallbacks) {
    }

    override fun unregisterComponentCallbacks(callback: ComponentCallbacks) {
    }

    override fun startActivity(intent: Intent) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.startActivity(intent)
    }

    override fun startActivity(intent: Intent, options: Bundle?) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.startActivity(intent, options)
    }

    override fun startActivities(intents: Array<Intent>) {
        val kept = PopupGuard.unsuppressedIntents(intents)
        if (kept.isNotEmpty()) super.startActivities(kept)
    }

    override fun startActivities(intents: Array<Intent>, options: Bundle?) {
        val kept = PopupGuard.unsuppressedIntents(intents)
        if (kept.isNotEmpty()) super.startActivities(kept, options)
    }

    override fun sendBroadcast(intent: Intent) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendBroadcast(intent)
    }

    override fun sendBroadcast(intent: Intent, receiverPermission: String?) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendBroadcast(intent, receiverPermission)
    }

    override fun sendBroadcastAsUser(intent: Intent, user: UserHandle) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendBroadcastAsUser(intent, user)
    }

    override fun sendBroadcastAsUser(
        intent: Intent,
        user: UserHandle,
        receiverPermission: String?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendBroadcastAsUser(intent, user, receiverPermission)
    }

    override fun sendOrderedBroadcast(intent: Intent, receiverPermission: String?) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendOrderedBroadcast(intent, receiverPermission)
    }

    override fun sendOrderedBroadcast(
        intent: Intent,
        receiverPermission: String?,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendOrderedBroadcast(
            intent, receiverPermission, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun sendOrderedBroadcastAsUser(
        intent: Intent,
        user: UserHandle,
        receiverPermission: String?,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendOrderedBroadcastAsUser(
            intent, user, receiverPermission, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun sendStickyBroadcast(intent: Intent) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendStickyBroadcast(intent)
    }

    override fun sendStickyOrderedBroadcast(
        intent: Intent,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendStickyOrderedBroadcast(
            intent, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun sendStickyBroadcastAsUser(intent: Intent, user: UserHandle) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendStickyBroadcastAsUser(intent, user)
    }

    override fun sendStickyOrderedBroadcastAsUser(
        intent: Intent,
        user: UserHandle,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendStickyOrderedBroadcastAsUser(
            intent, user, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun removeStickyBroadcast(intent: Intent) {
        if (PopupGuard.isSuppressedCaller()) return
        super.removeStickyBroadcast(intent)
    }

    override fun removeStickyBroadcastAsUser(intent: Intent, user: UserHandle) {
        if (PopupGuard.isSuppressedCaller()) return
        super.removeStickyBroadcastAsUser(intent, user)
    }

    // A suppressed caller must not start a service (announcer
    // keep-alive / delayed popup) or register a receiver whose
    // onReceive would hand it a platform context; legitimate
    // provider services/receivers keep working unchanged.
    override fun startService(intent: Intent): ComponentName? =
        if (PopupGuard.isSuppressedCaller()) null else super.startService(intent)

    override fun startForegroundService(intent: Intent): ComponentName? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            super.startForegroundService(intent)
        }

    override fun startInstrumentation(
        className: ComponentName,
        profileFile: String?,
        arguments: Bundle?,
    ): Boolean =
        if (PopupGuard.isSuppressedCaller()) {
            false
        } else {
            super.startInstrumentation(className, profileFile, arguments)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            super.registerReceiver(receiver, filter)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
        flags: Int,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            super.registerReceiver(receiver, filter, flags)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
        broadcastPermission: String?,
        scheduler: Handler?,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            super.registerReceiver(receiver, filter, broadcastPermission, scheduler)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
        broadcastPermission: String?,
        scheduler: Handler?,
        flags: Int,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            super.registerReceiver(
                receiver, filter, broadcastPermission, scheduler, flags,
            )
        }

    // Derived contexts must not leak the real Application:
    // every create*Context result is re-wrapped, preserving
    // the derived configuration/display/storage itself.
    override fun createConfigurationContext(overrideConfiguration: Configuration): Context =
        SanitizedLoadContext(super.createConfigurationContext(overrideConfiguration))

    override fun createDisplayContext(display: Display): Context =
        SanitizedLoadContext(super.createDisplayContext(display))

    override fun createDeviceProtectedStorageContext(): Context =
        SanitizedLoadContext(super.createDeviceProtectedStorageContext())

    override fun createPackageContext(packageName: String, flags: Int): Context =
        SanitizedLoadContext(super.createPackageContext(packageName, flags))

    override fun createContextForSplit(splitName: String): Context =
        SanitizedLoadContext(super.createContextForSplit(splitName))

    override fun createAttributionContext(attributionTag: String?): Context =
        SanitizedLoadContext(super.createAttributionContext(attributionTag))

    override fun createWindowContext(
        display: Display,
        type: Int,
        options: Bundle?,
    ): Context =
        SanitizedLoadContext(super.createWindowContext(display, type, options))

    override fun createWindowContext(type: Int, options: Bundle?): Context =
        SanitizedLoadContext(super.createWindowContext(type, options))

    override fun createContext(contextParams: ContextParams): Context =
        SanitizedLoadContext(super.createContext(contextParams))

    override fun createDeviceContext(deviceId: Int): Context =
        SanitizedLoadContext(super.createDeviceContext(deviceId))
}

/**
 * Load-time wrapper handed to every non-captcha-allowlist
 * plugin. Delegates everything to the real application
 * context except getApplicationContext() (the sanitized
 * dummy), getBaseContext() (the terminating
 * [SanitizedTerminalContext] — unwrapping stops there with
 * no Activity found, instead of recursing on itself),
 * component-callback registration from suppressed callers,
 * and suppressed intents/services/receivers. Not an Activity,
 * so hard-cast load() plugins still throw
 * ClassCastException and take PluginManager's real-context
 * retry exactly as before.
 */
class SanitizedLoadContext(base: Context) : ContextWrapper(base) {

    internal val sanitizedApp: SanitizedApplication =
        PopupGuard.sanitizedApplication(base)

    private val terminalContext: SanitizedTerminalContext =
        SanitizedTerminalContext(base) { sanitizedApp }

    override fun getApplicationContext(): Context = sanitizedApp

    override fun getBaseContext(): Context = terminalContext

    override fun registerComponentCallbacks(callback: ComponentCallbacks) {
        if (PopupGuard.isSuppressedCaller()) return
        super.registerComponentCallbacks(callback)
    }

    override fun startActivity(intent: Intent) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.startActivity(intent)
    }

    override fun startActivity(intent: Intent, options: Bundle?) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.startActivity(intent, options)
    }

    override fun startActivities(intents: Array<Intent>) {
        val kept = PopupGuard.unsuppressedIntents(intents)
        if (kept.isNotEmpty()) super.startActivities(kept)
    }

    override fun startActivities(intents: Array<Intent>, options: Bundle?) {
        val kept = PopupGuard.unsuppressedIntents(intents)
        if (kept.isNotEmpty()) super.startActivities(kept, options)
    }

    override fun sendBroadcast(intent: Intent) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendBroadcast(intent)
    }

    override fun sendBroadcast(intent: Intent, receiverPermission: String?) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendBroadcast(intent, receiverPermission)
    }

    override fun sendBroadcastAsUser(intent: Intent, user: UserHandle) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendBroadcastAsUser(intent, user)
    }

    override fun sendBroadcastAsUser(
        intent: Intent,
        user: UserHandle,
        receiverPermission: String?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendBroadcastAsUser(intent, user, receiverPermission)
    }

    override fun sendOrderedBroadcast(intent: Intent, receiverPermission: String?) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendOrderedBroadcast(intent, receiverPermission)
    }

    override fun sendOrderedBroadcast(
        intent: Intent,
        receiverPermission: String?,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendOrderedBroadcast(
            intent, receiverPermission, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun sendOrderedBroadcastAsUser(
        intent: Intent,
        user: UserHandle,
        receiverPermission: String?,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendOrderedBroadcastAsUser(
            intent, user, receiverPermission, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun sendStickyBroadcast(intent: Intent) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendStickyBroadcast(intent)
    }

    override fun sendStickyOrderedBroadcast(
        intent: Intent,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendStickyOrderedBroadcast(
            intent, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun sendStickyBroadcastAsUser(intent: Intent, user: UserHandle) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendStickyBroadcastAsUser(intent, user)
    }

    override fun sendStickyOrderedBroadcastAsUser(
        intent: Intent,
        user: UserHandle,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        super.sendStickyOrderedBroadcastAsUser(
            intent, user, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun removeStickyBroadcast(intent: Intent) {
        if (PopupGuard.isSuppressedCaller()) return
        super.removeStickyBroadcast(intent)
    }

    override fun removeStickyBroadcastAsUser(intent: Intent, user: UserHandle) {
        if (PopupGuard.isSuppressedCaller()) return
        super.removeStickyBroadcastAsUser(intent, user)
    }

    override fun startService(intent: Intent): ComponentName? =
        if (PopupGuard.isSuppressedCaller()) null else super.startService(intent)

    override fun startForegroundService(intent: Intent): ComponentName? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            super.startForegroundService(intent)
        }

    override fun startInstrumentation(
        className: ComponentName,
        profileFile: String?,
        arguments: Bundle?,
    ): Boolean =
        if (PopupGuard.isSuppressedCaller()) {
            false
        } else {
            super.startInstrumentation(className, profileFile, arguments)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            super.registerReceiver(receiver, filter)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
        flags: Int,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            super.registerReceiver(receiver, filter, flags)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
        broadcastPermission: String?,
        scheduler: Handler?,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            super.registerReceiver(receiver, filter, broadcastPermission, scheduler)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
        broadcastPermission: String?,
        scheduler: Handler?,
        flags: Int,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            super.registerReceiver(
                receiver, filter, broadcastPermission, scheduler, flags,
            )
        }

    // Derived contexts must not leak the real Application.
    override fun createConfigurationContext(overrideConfiguration: Configuration): Context =
        SanitizedLoadContext(super.createConfigurationContext(overrideConfiguration))

    override fun createDisplayContext(display: Display): Context =
        SanitizedLoadContext(super.createDisplayContext(display))

    override fun createDeviceProtectedStorageContext(): Context =
        SanitizedLoadContext(super.createDeviceProtectedStorageContext())

    override fun createPackageContext(packageName: String, flags: Int): Context =
        SanitizedLoadContext(super.createPackageContext(packageName, flags))

    override fun createContextForSplit(splitName: String): Context =
        SanitizedLoadContext(super.createContextForSplit(splitName))

    override fun createAttributionContext(attributionTag: String?): Context =
        SanitizedLoadContext(super.createAttributionContext(attributionTag))

    override fun createWindowContext(
        display: Display,
        type: Int,
        options: Bundle?,
    ): Context =
        SanitizedLoadContext(super.createWindowContext(display, type, options))

    override fun createWindowContext(type: Int, options: Bundle?): Context =
        SanitizedLoadContext(super.createWindowContext(type, options))

    override fun createContext(contextParams: ContextParams): Context =
        SanitizedLoadContext(super.createContext(contextParams))

    override fun createDeviceContext(deviceId: Int): Context =
        SanitizedLoadContext(super.createDeviceContext(deviceId))
}

/**
 * The terminating end of a sanitized unwrap chain.
 *
 * Deliberately a direct [Context] subclass — NOT an Activity
 * and NOT a [ContextWrapper] — so the standard unwrap shapes
 * (`when (this) { is Activity -> …; is ContextWrapper ->
 * baseContext.…; else -> null }`, tailrec or while-loop)
 * stop here and report "no Activity" instead of recursing
 * forever on a self-referential getBaseContext(). There is
 * no getBaseContext() on a plain Context to recurse into.
 *
 * Every operation delegates to the real (application or
 * derived) context, so a plugin that unwraps to here and
 * keeps using the result as a Context — resources, prefs,
 * files, package, system services — works unchanged. The
 * only identity it exposes is the sanitized dummy:
 * getApplicationContext() returns [sanitizedApplication],
 * whose lifecycle registration is swallowed, and suppressed
 * intents/services/receivers are dropped exactly as on the
 * wrapper contexts. The real Application is never returned.
 */
class SanitizedTerminalContext(
    private val real: Context,
    private val appProvider: () -> SanitizedApplication,
) : Context() {

    internal val sanitizedApplication: SanitizedApplication
        get() = appProvider()

    override fun getApplicationContext(): Context = sanitizedApplication

    override fun registerComponentCallbacks(callback: ComponentCallbacks) {
        if (PopupGuard.isSuppressedCaller()) return
        real.registerComponentCallbacks(callback)
    }

    override fun unregisterComponentCallbacks(callback: ComponentCallbacks) {
        real.unregisterComponentCallbacks(callback)
    }

    override fun startActivity(intent: Intent) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.startActivity(intent)
    }

    override fun startActivity(intent: Intent, options: Bundle?) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.startActivity(intent, options)
    }

    override fun startActivities(intents: Array<Intent>) {
        val kept = PopupGuard.unsuppressedIntents(intents)
        if (kept.isNotEmpty()) real.startActivities(kept)
    }

    override fun startActivities(intents: Array<Intent>, options: Bundle?) {
        val kept = PopupGuard.unsuppressedIntents(intents)
        if (kept.isNotEmpty()) real.startActivities(kept, options)
    }

    override fun sendBroadcast(intent: Intent) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.sendBroadcast(intent)
    }

    override fun sendBroadcast(intent: Intent, receiverPermission: String?) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.sendBroadcast(intent, receiverPermission)
    }

    override fun sendBroadcastAsUser(intent: Intent, user: UserHandle) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.sendBroadcastAsUser(intent, user)
    }

    override fun sendBroadcastAsUser(
        intent: Intent,
        user: UserHandle,
        receiverPermission: String?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.sendBroadcastAsUser(intent, user, receiverPermission)
    }

    override fun sendOrderedBroadcast(intent: Intent, receiverPermission: String?) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.sendOrderedBroadcast(intent, receiverPermission)
    }

    override fun sendOrderedBroadcast(
        intent: Intent,
        receiverPermission: String?,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.sendOrderedBroadcast(
            intent, receiverPermission, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun sendOrderedBroadcastAsUser(
        intent: Intent,
        user: UserHandle,
        receiverPermission: String?,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.sendOrderedBroadcastAsUser(
            intent, user, receiverPermission, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun sendStickyBroadcast(intent: Intent) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.sendStickyBroadcast(intent)
    }

    override fun sendStickyOrderedBroadcast(
        intent: Intent,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.sendStickyOrderedBroadcast(
            intent, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun sendStickyBroadcastAsUser(intent: Intent, user: UserHandle) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.sendStickyBroadcastAsUser(intent, user)
    }

    override fun sendStickyOrderedBroadcastAsUser(
        intent: Intent,
        user: UserHandle,
        resultReceiver: BroadcastReceiver?,
        scheduler: Handler?,
        initialCode: Int,
        initialData: String?,
        initialExtras: Bundle?,
    ) {
        if (PopupGuard.isSuppressedIntent(intent)) return
        real.sendStickyOrderedBroadcastAsUser(
            intent, user, resultReceiver, scheduler,
            initialCode, initialData, initialExtras,
        )
    }

    override fun removeStickyBroadcast(intent: Intent) {
        if (PopupGuard.isSuppressedCaller()) return
        real.removeStickyBroadcast(intent)
    }

    override fun removeStickyBroadcastAsUser(intent: Intent, user: UserHandle) {
        if (PopupGuard.isSuppressedCaller()) return
        real.removeStickyBroadcastAsUser(intent, user)
    }

    override fun startService(intent: Intent): ComponentName? =
        if (PopupGuard.isSuppressedCaller()) null else real.startService(intent)

    override fun startForegroundService(intent: Intent): ComponentName? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            real.startForegroundService(intent)
        }

    override fun stopService(intent: Intent): Boolean = real.stopService(intent)

    override fun bindService(
        intent: Intent,
        connection: ServiceConnection,
        flags: Int,
    ): Boolean = real.bindService(intent, connection, flags)

    override fun unbindService(connection: ServiceConnection) {
        real.unbindService(connection)
    }

    override fun startInstrumentation(
        className: ComponentName,
        profileFile: String?,
        arguments: Bundle?,
    ): Boolean =
        if (PopupGuard.isSuppressedCaller()) {
            false
        } else {
            real.startInstrumentation(className, profileFile, arguments)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            real.registerReceiver(receiver, filter)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
        flags: Int,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            real.registerReceiver(receiver, filter, flags)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
        broadcastPermission: String?,
        scheduler: Handler?,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            real.registerReceiver(receiver, filter, broadcastPermission, scheduler)
        }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter,
        broadcastPermission: String?,
        scheduler: Handler?,
        flags: Int,
    ): Intent? =
        if (PopupGuard.isSuppressedCaller()) {
            null
        } else {
            real.registerReceiver(
                receiver, filter, broadcastPermission, scheduler, flags,
            )
        }

    override fun unregisterReceiver(receiver: BroadcastReceiver) {
        real.unregisterReceiver(receiver)
    }

    // Derived contexts re-wrapped, never the real Application.
    override fun createConfigurationContext(overrideConfiguration: Configuration): Context =
        SanitizedLoadContext(real.createConfigurationContext(overrideConfiguration))

    override fun createDisplayContext(display: Display): Context =
        SanitizedLoadContext(real.createDisplayContext(display))

    override fun createDeviceProtectedStorageContext(): Context =
        SanitizedLoadContext(real.createDeviceProtectedStorageContext())

    override fun createPackageContext(packageName: String, flags: Int): Context =
        SanitizedLoadContext(real.createPackageContext(packageName, flags))

    override fun createContextForSplit(splitName: String): Context =
        SanitizedLoadContext(real.createContextForSplit(splitName))

    override fun createAttributionContext(attributionTag: String?): Context =
        SanitizedLoadContext(real.createAttributionContext(attributionTag))

    override fun createWindowContext(
        display: Display,
        type: Int,
        options: Bundle?,
    ): Context =
        SanitizedLoadContext(real.createWindowContext(display, type, options))

    override fun createWindowContext(type: Int, options: Bundle?): Context =
        SanitizedLoadContext(real.createWindowContext(type, options))

    override fun createContext(contextParams: ContextParams): Context =
        SanitizedLoadContext(real.createContext(contextParams))

    override fun createDeviceContext(deviceId: Int): Context =
        SanitizedLoadContext(real.createDeviceContext(deviceId))

    // ---- plain delegation to the real context ----

    override fun getResources(): Resources = real.resources

    override fun getTheme(): Resources.Theme = real.theme

    override fun setTheme(resId: Int) {
        real.setTheme(resId)
    }

    override fun getClassLoader(): ClassLoader = real.classLoader

    override fun getPackageName(): String = real.packageName

    override fun getPackageCodePath(): String = real.packageCodePath

    override fun getPackageResourcePath(): String = real.packageResourcePath

    override fun getPackageManager(): PackageManager = real.packageManager

    override fun getApplicationInfo(): ApplicationInfo = real.applicationInfo

    override fun getAssets(): AssetManager = real.assets

    override fun getContentResolver(): ContentResolver = real.contentResolver

    override fun getMainLooper(): Looper = real.mainLooper

    override fun getMainExecutor(): Executor = real.mainExecutor

    override fun getSystemService(name: String): Any? = real.getSystemService(name)

    override fun getSystemServiceName(serviceClass: Class<*>): String? =
        real.getSystemServiceName(serviceClass)

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        real.getSharedPreferences(name, mode)

    override fun deleteSharedPreferences(name: String): Boolean =
        real.deleteSharedPreferences(name)

    override fun moveSharedPreferencesFrom(
        sourceContext: Context,
        name: String,
    ): Boolean = real.moveSharedPreferencesFrom(sourceContext, name)

    override fun getFilesDir(): File = real.filesDir

    override fun getNoBackupFilesDir(): File = real.noBackupFilesDir

    override fun getExternalFilesDir(type: String?): File? =
        real.getExternalFilesDir(type)

    override fun getExternalFilesDirs(type: String?): Array<File> =
        real.getExternalFilesDirs(type)

    override fun getObbDir(): File = real.obbDir

    override fun getObbDirs(): Array<File> = real.obbDirs

    override fun getCacheDir(): File = real.cacheDir

    override fun getCodeCacheDir(): File = real.codeCacheDir

    override fun getExternalCacheDir(): File? = real.externalCacheDir

    override fun getExternalCacheDirs(): Array<File> = real.externalCacheDirs

    override fun getExternalMediaDirs(): Array<File> = real.externalMediaDirs

    override fun getDataDir(): File = real.dataDir

    override fun isDeviceProtectedStorage(): Boolean = real.isDeviceProtectedStorage

    override fun getDir(name: String, mode: Int): File = real.getDir(name, mode)

    override fun openFileInput(name: String): FileInputStream = real.openFileInput(name)

    override fun openFileOutput(name: String, mode: Int): FileOutputStream =
        real.openFileOutput(name, mode)

    override fun deleteFile(name: String): Boolean = real.deleteFile(name)

    override fun getFileStreamPath(name: String): File = real.getFileStreamPath(name)

    override fun fileList(): Array<String> = real.fileList()

    override fun getDatabasePath(name: String): File = real.getDatabasePath(name)

    override fun openOrCreateDatabase(
        name: String,
        mode: Int,
        factory: SQLiteDatabase.CursorFactory?,
    ): SQLiteDatabase = real.openOrCreateDatabase(name, mode, factory)

    override fun openOrCreateDatabase(
        name: String,
        mode: Int,
        factory: SQLiteDatabase.CursorFactory?,
        errorHandler: DatabaseErrorHandler?,
    ): SQLiteDatabase = real.openOrCreateDatabase(name, mode, factory, errorHandler)

    override fun deleteDatabase(name: String): Boolean = real.deleteDatabase(name)

    override fun moveDatabaseFrom(sourceContext: Context, name: String): Boolean =
        real.moveDatabaseFrom(sourceContext, name)

    override fun databaseList(): Array<String> = real.databaseList()

    override fun getWallpaper(): Drawable? = real.wallpaper

    override fun peekWallpaper(): Drawable? = real.peekWallpaper()

    override fun getWallpaperDesiredMinimumWidth(): Int =
        real.wallpaperDesiredMinimumWidth

    override fun getWallpaperDesiredMinimumHeight(): Int =
        real.wallpaperDesiredMinimumHeight

    override fun setWallpaper(bitmap: Bitmap) {
        real.setWallpaper(bitmap)
    }

    override fun setWallpaper(data: InputStream) {
        real.setWallpaper(data)
    }

    override fun clearWallpaper() {
        real.clearWallpaper()
    }

    override fun startIntentSender(
        intent: IntentSender,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int,
    ) {
        if (PopupGuard.isSuppressedCaller()) return
        real.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags)
    }

    override fun startIntentSender(
        intent: IntentSender,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int,
        options: Bundle?,
    ) {
        if (PopupGuard.isSuppressedCaller()) return
        real.startIntentSender(
            intent, fillInIntent, flagsMask, flagsValues, extraFlags, options,
        )
    }

    override fun grantUriPermission(toPackage: String, uri: Uri, modeFlags: Int) {
        real.grantUriPermission(toPackage, uri, modeFlags)
    }

    override fun revokeUriPermission(uri: Uri, modeFlags: Int) {
        real.revokeUriPermission(uri, modeFlags)
    }

    override fun revokeUriPermission(toPackage: String, uri: Uri, modeFlags: Int) {
        real.revokeUriPermission(toPackage, uri, modeFlags)
    }

    override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
        real.checkPermission(permission, pid, uid)

    override fun checkCallingPermission(permission: String): Int =
        real.checkCallingPermission(permission)

    override fun checkCallingOrSelfPermission(permission: String): Int =
        real.checkCallingOrSelfPermission(permission)

    override fun checkSelfPermission(permission: String): Int =
        real.checkSelfPermission(permission)

    override fun checkUriPermission(
        uri: Uri,
        pid: Int,
        uid: Int,
        modeFlags: Int,
    ): Int = real.checkUriPermission(uri, pid, uid, modeFlags)

    override fun checkCallingUriPermission(uri: Uri, modeFlags: Int): Int =
        real.checkCallingUriPermission(uri, modeFlags)

    override fun checkCallingOrSelfUriPermission(uri: Uri, modeFlags: Int): Int =
        real.checkCallingOrSelfUriPermission(uri, modeFlags)

    override fun checkUriPermission(
        uri: Uri?,
        readPermission: String?,
        writePermission: String?,
        pid: Int,
        uid: Int,
        modeFlags: Int,
    ): Int = real.checkUriPermission(
        uri, readPermission, writePermission, pid, uid, modeFlags,
    )

    override fun enforcePermission(permission: String, pid: Int, uid: Int, message: String?) {
        real.enforcePermission(permission, pid, uid, message)
    }

    override fun enforceCallingPermission(permission: String, message: String?) {
        real.enforceCallingPermission(permission, message)
    }

    override fun enforceCallingOrSelfPermission(permission: String, message: String?) {
        real.enforceCallingOrSelfPermission(permission, message)
    }

    override fun enforceCallingUriPermission(uri: Uri, modeFlags: Int, message: String?) {
        real.enforceCallingUriPermission(uri, modeFlags, message)
    }

    override fun enforceCallingOrSelfUriPermission(
        uri: Uri,
        modeFlags: Int,
        message: String?,
    ) {
        real.enforceCallingOrSelfUriPermission(uri, modeFlags, message)
    }

    override fun enforceUriPermission(
        uri: Uri,
        pid: Int,
        uid: Int,
        modeFlags: Int,
        message: String?,
    ) {
        real.enforceUriPermission(uri, pid, uid, modeFlags, message)
    }

    override fun enforceUriPermission(
        uri: Uri?,
        readPermission: String?,
        writePermission: String?,
        pid: Int,
        uid: Int,
        modeFlags: Int,
        message: String?,
    ) {
        real.enforceUriPermission(
            uri, readPermission, writePermission, pid, uid, modeFlags, message,
        )
    }

    override fun getAttributionTag(): String? = real.attributionTag

    override fun getAttributionSource(): AttributionSource = real.attributionSource

    override fun getOpPackageName(): String = real.opPackageName

    override fun getParams(): ContextParams = real.params ?: ContextParams.Builder().build()

    override fun getDeviceId(): Int = real.deviceId

    override fun getDisplay(): Display = real.display

    override fun isRestricted(): Boolean = real.isRestricted

    override fun isUiContext(): Boolean = real.isUiContext
}
