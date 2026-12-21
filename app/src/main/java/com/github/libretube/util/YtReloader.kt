package com.github.libretube.util

import com.github.libretube.util.YtStreamError.Kind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * YT: tries a failed video again behind the shown error, by the times of [YtAutoRetry] and at once
 * on another network ([networkChanges]). Only while the player is [inSight]: a video must not
 * start by itself while the user is somewhere else.
 */
class YtReloader(
    private val networkChanges: Flow<Unit>,
    private val inSight: Flow<Boolean>,
    private val laterDelayMs: (Kind, Int) -> Long? = YtAutoRetry::laterDelayMs,
    /** A new network needs a moment until it carries data. */
    private val settleMs: Long = 2_000,
    private val load: suspend () -> Unit,
) {
    /**
     * Returns null once [load] succeeded (or if trying [kind] again makes no sense), else the
     * error that ended it: another reason than [kind], for the caller to show.
     */
    suspend fun run(kind: Kind): Exception? {
        if (!YtAutoRetry.onNetworkChange(kind)) return null
        var tries = 0
        while (true) {
            val changed = withTimeoutOrNull(laterDelayMs(kind, tries) ?: Long.MAX_VALUE) { networkChanges.first() } != null
            if (changed) delay(settleMs) else tries++
            inSight.first { it }
            try {
                load()
                return null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (YtStreamError.classify(e) != kind) return e
            }
        }
    }
}
