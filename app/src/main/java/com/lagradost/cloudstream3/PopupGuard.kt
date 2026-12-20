package com.lagradost.cloudstream3

import android.app.Application
import android.content.ComponentCallbacks
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.Display
import app.netlify.zaynplay.engine.EngineLogger

/**
 * Generic Donate / Telegram / Announcer popup suppression for
 * EVERY provider (owner order: not only MicroTV/HindiDrama).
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
 *
 * What is deliberately preserved:
 *  - The captcha-solver allowlist in PluginManager (MLSBD &
 *    kin) still loads with the real Activity: its solver shows
 *    an AlertDialog from the stored load context and can never
 *    show on an application context.
 *  - Legitimate provider dialogs that fetch the Activity via
 *    CommonActivity (Cloudflare/captcha solvers, toasts,
 *    settings/domain pickers) keep getting it: only
 *    donat/telegram/announc/allforu caller signals are
 *    withheld, and fragment content dismissal exempts
 *    captcha/cloudflare/verify text outright.
 *  - Registration / feed / search / details / loadLinks: the
 *    sanitized contexts delegate resources, prefs, files,
 *    package and system services to the real application
 *    context unchanged; only identity, lifecycle/component
 *    callback registration and suppressed intents differ.
 *  - Hard-cast load() plugins (30 proven dexes, incl. 9 CNC):
 *    PluginManager's ClassCastException retry with the real
 *    context is preserved, so they still register; their
 *    donation fragments are caught by the backstop.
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
 */
object PopupGuard {

    /**
     * Caller signals for Donate/Telegram/Announcer code, matched
     * against class AND method names on the calling stack, in
     * any package: DonationManager, showDonateDialog,
     * TelegramPromo, Announcer, AnnouncementManager,
     * com.allforu.* all match; provider/feed/search/details/
     * loadLinks/captcha code does not.
     */
    private val callerSignals = listOf("donat", "telegram", "announc", "allforu")

    fun isSuppressedCaller(
        stack: Array<StackTraceElement> = Thread.currentThread().stackTrace,
    ): Boolean = stack.any { frame ->
        callerSignals.any { signal ->
            frame.className.contains(signal, ignoreCase = true) ||
                frame.methodName.contains(signal, ignoreCase = true)
        }
    }

    /** Fragment class-name / tag signal (pre-show dismissal). */
    fun isSuppressedFragmentName(className: String, tag: String?): Boolean =
        callerSignals.any { signal ->
            className.contains(signal, ignoreCase = true) ||
                (tag?.contains(signal, ignoreCase = true) == true)
        }

    /**
     * Intent signal: Telegram links (t.me / telegram.me /
     * telegram.org / tg: scheme) are dropped from sanitized
     * contexts whoever sends them; a suppressed caller loses
     * every startActivity/sendBroadcast. Legitimate external
     * intents (browser, external player, share) pass through.
     */
    fun isSuppressedIntent(intent: Intent?): Boolean {
        if (isSuppressedCaller()) return true
        val data = intent?.data ?: return false
        if (data.scheme.equals("tg", ignoreCase = true)) return true
        val host = data.host?.lowercase() ?: return false
        return host == "t.me" || host.endsWith(".t.me") ||
            host == "telegram.me" || host.endsWith(".telegram.me") ||
            host == "telegram.org" || host.endsWith(".telegram.org")
    }

    /** Toast text signal (CommonActivity.showToast gate). */
    fun isSuppressedToastText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val t = text.lowercase()
        return t.contains("donat") || t.contains("telegram") || t.contains("t.me/")
    }

    /**
     * Dialog-content decision for the fragment backstop: true
     * only for a Donate/Telegram popup shape. Captcha /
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
        if (t.contains("t.me/") || t.contains("telegram.me/")) return true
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
        val appBase = base.applicationContext ?: base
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
        SanitizedLoadContext(base.applicationContext ?: base)
}

/**
 * Delegating dummy Application: every Context operation goes
 * to the real application context except identity
 * (getApplicationContext/getBaseContext return this, so the
 * real Application cannot be unwrapped), lifecycle/component
 * callback registration (swallowed — the announcer
 * activity-steal mechanism, for every provider), and
 * suppressed startActivity/sendBroadcast intents.
 * `(context.applicationContext as Application)` still
 * succeeds, so load()/registration never aborts on the cast.
 */
class SanitizedApplication(base: Context) : Application() {
    init {
        super.attachBaseContext(base)
    }

    override fun getApplicationContext(): Context = this

    override fun getBaseContext(): Context = this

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

    override fun sendBroadcast(intent: Intent) {
        if (PopupGuard.isSuppressedCaller()) return
        super.sendBroadcast(intent)
    }

    // Derived contexts must not leak the real Application.
    override fun createConfigurationContext(overrideConfiguration: Configuration): Context =
        PopupGuard.sanitizedLoadContext(super.createConfigurationContext(overrideConfiguration))

    override fun createDisplayContext(display: Display): Context =
        PopupGuard.sanitizedLoadContext(super.createDisplayContext(display))

    override fun createDeviceProtectedStorageContext(): Context =
        PopupGuard.sanitizedLoadContext(super.createDeviceProtectedStorageContext())
}

/**
 * Load-time wrapper handed to every non-captcha-allowlist
 * plugin. Delegates everything to the real application
 * context except getApplicationContext() (the sanitized
 * dummy), getBaseContext() (itself, not unwrappable),
 * component-callback registration from suppressed callers,
 * and suppressed intents.
 */
class SanitizedLoadContext(base: Context) : ContextWrapper(base) {
    private val sanitizedApp = PopupGuard.sanitizedApplication(base)

    override fun getApplicationContext(): Context = sanitizedApp

    override fun getBaseContext(): Context = this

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

    override fun sendBroadcast(intent: Intent) {
        if (PopupGuard.isSuppressedCaller()) return
        super.sendBroadcast(intent)
    }

    override fun createConfigurationContext(overrideConfiguration: Configuration): Context =
        SanitizedLoadContext(super.createConfigurationContext(overrideConfiguration))

    override fun createDisplayContext(display: Display): Context =
        SanitizedLoadContext(super.createDisplayContext(display))

    override fun createDeviceProtectedStorageContext(): Context =
        SanitizedLoadContext(super.createDeviceProtectedStorageContext())
}
