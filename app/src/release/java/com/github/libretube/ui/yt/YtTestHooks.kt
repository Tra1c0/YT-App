package com.github.libretube.ui.yt

import android.app.Activity
import android.content.Intent

/**
 * Release no-op stub for [YtTestHooks]. Emulator test hooks live exclusively in the `debug`
 * source set so no test instrumentation or fake-download helpers ship in release APKs.
 */
object YtTestHooks {
    const val gestureLog: Boolean = false

    inline fun log(tag: String, message: () -> String) = Unit

    fun apply(activity: Activity, intent: Intent) = Unit
}
