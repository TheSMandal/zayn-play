package com.lagradost.cloudstream3.plugins

import android.content.Context
import android.content.res.Resources
import android.util.Log
import com.lagradost.cloudstream3.actions.VideoClickAction
import com.lagradost.cloudstream3.actions.VideoClickActionHolder
import kotlin.Throws

abstract class Plugin : BasePlugin() {
    /** (v0.2.9) Fix A: the `$stable` field — REMOVED (Phase 1 native Home).
     * This companion @JvmField used to land a PUBLIC STATIC `$stable` in
     * Plugin because Kotlin 2.x-compiled plugins read it in their <clinit>
     * (AnichiPlugin does `sget Plugin->$stable`) and Kotlin 1.9.24 emits
     * none. Once the Compose compiler plugin is enabled, the compiler
     * itself emits a `$stable` static field for every class it compiles —
     * including Plugin — which collides with the manual one
     * (CONFLICTING_JVM_DECLARATIONS, and kotlinc 1.9.24 then crashes
     * rendering that diagnostic). The compiler-generated field keeps the
     * plugins working (the field still exists), so the manual copy is
     * deleted. Do NOT re-add it while Compose is enabled. NOTE: this
     * relies on the compiler emitting `$stable` for Plugin (an abstract
     * class with var properties); the built APK's dex must be checked for
     * Plugin.$stable before release, and plugin loading verified on
     * device — if the field is ever absent, external Kotlin 2.x plugins
     * fail to load.
     */

    /**
     * Called when your Plugin is loaded
     * @param context Context
     */
    @Throws(Throwable::class)
    open fun load(context: Context) {
        // If not overridden by an extension then try the cross-platform load()
        load()
    }

    /**
     * Used to register VideoClickAction instances
     * @param element VideoClickAction you want to register
     */
    fun registerVideoClickAction(element: VideoClickAction) {
        Log.i(PLUGIN_TAG, "Adding ${element.name} VideoClickAction")
        element.sourcePlugin = this.filename
        VideoClickActionHolder.allVideoClickActions.add(element)
    }

    /**
     * This will contain your resources if you specified requiresResources in gradle
     */
    var resources: Resources? = null

    /**
     * This will add a button in the settings allowing you to add custom settings
     */
    var openSettings: ((context: Context) -> Unit)? = null
}
