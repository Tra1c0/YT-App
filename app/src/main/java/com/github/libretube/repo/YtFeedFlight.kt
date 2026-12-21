package com.github.libretube.repo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.CopyOnWriteArrayList

/**
 * YT: one network refresh of the subscription feed at a time. The home's pull, the
 * subscriptions tab's pull and its background refresh all asked for a full refresh on their
 * own, so switching tabs during a refresh started a second walk over every channel next to
 * the first (twice the requests, and YouTube throttles sooner). A caller that comes while a
 * refresh runs now waits for that one and gets its result and its progress.
 *
 * Only a refresh of the same channels is shared: a refresh of all of them that joined the one of a
 * channel group ended without having asked for the others. It waits for that one, then runs.
 *
 * The refresh runs in its own scope, so a caller that goes away (the home cancels its load job
 * on every reload) does not cancel it for the others.
 */
class YtFeedFlight<T>(private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
    private class Flight<T>(val what: Any, val deferred: Deferred<T>, val listeners: MutableList<(FeedProgress) -> Unit>)

    private val lock = Mutex()
    private var current: Flight<T>? = null

    /** True while a refresh runs. */
    val running: Boolean get() = current?.deferred?.isActive == true

    /**
     * Runs [block], or joins the refresh already running if it is also one of [what] (compared
     * with equals). [onProgress] gets the progress of the refresh whose result this call returns.
     */
    suspend fun run(what: Any, onProgress: (FeedProgress) -> Unit, block: suspend ((FeedProgress) -> Unit) -> T): T {
        while (true) {
            val flight = lock.withLock {
                current?.takeIf { it.deferred.isActive }?.also { if (it.what == what) it.listeners.add(onProgress) }
                    ?: run {
                        val listeners = CopyOnWriteArrayList<(FeedProgress) -> Unit>(listOf(onProgress))
                        val deferred = scope.async {
                            block { progress -> listeners.forEach { it(progress) } }
                        }
                        Flight(what, deferred, listeners).also { current = it }
                    }
            }
            if (flight.what == what) return flight.deferred.await()
            // however it ends: its error belongs to its own callers
            flight.deferred.join()
        }
    }
}
