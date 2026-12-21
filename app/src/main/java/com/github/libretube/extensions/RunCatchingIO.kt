package com.github.libretube.extensions

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Runs [block] in the background; an error ends in [onError] (the log), being cancelled is none. */
fun runCatchingIO(
    onError: (Throwable) -> Unit = { Log.w("runCatchingIO", "background work failed", it) },
    block: suspend () -> Unit
) = CoroutineScope(Dispatchers.IO).launch {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        onError(e)
    }
}
