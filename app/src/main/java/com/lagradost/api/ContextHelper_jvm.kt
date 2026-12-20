package com.lagradost.api

import android.content.Context
import com.lagradost.cloudstream3.PopupGuard
import java.lang.ref.WeakReference

/**
 * (v0.2.10) Upstream's multiplatform ContextHelper (library module,
 * com.lagradost.api), restored in this file. The file name is
 * deliberate: a Kotlin file ContextHelper_jvm.kt compiles to the
 * class `ContextHelper_jvmKt`, which is exactly what StreamCenter's
 * Cloudflare session helper calls (getContext()). (An earlier
 * ContextHelper_jvmKt.kt compiled to ContextHelper_jvmKtKt, which
 * nothing calls.)
 *
 * The implementation is upstream's real one: a WeakReference set by
 * setContext() — MainActivity sets it to the application context at
 * startup — and getContext() returns it. This file REPLACES the
 * host's old ContextHelper.kt (same package, same functions, same
 * behaviour); the old file was deleted because two top-level
 * getContext()/setContext() in one package are a compile error.
 */
private var contextRef: WeakReference<Context>? = null

/**
 * Helper function for Android specific context. Not usable in JVM.
 * Do not use this unless absolutely necessary.
 */
// Sanitized (PopupGuard): plugins reading the host context
// here get the delegating dummy Application, so lifecycle
// registration through this channel cannot steal the
// Activity for a Donate/Telegram/Announcer popup from any
// provider. The host WebViewResolver builds its captcha
// WebView on this context exactly as on the application
// context today (all operations delegate).
fun getContext(): Any? = contextRef?.get()?.let { PopupGuard.sanitizedApplication(it) }

fun setContext(context: Any?) {
    contextRef = (context as? Context)?.let { WeakReference(it) }
}
