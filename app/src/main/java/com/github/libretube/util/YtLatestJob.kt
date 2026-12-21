package com.github.libretube.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * YT: at most one job; a new one ends the one before. Two quick video switches used to load side
 * by side, and the slower answer won. A blocking request of the job before may still run to its
 * end, but nothing after it does: call [start] and [cancel] on the thread of [scope].
 */
class YtLatestJob(private val scope: CoroutineScope) {
    private var job: Job? = null

    fun start(block: suspend CoroutineScope.() -> Unit) {
        val before = job
        // the new job runs its first part at once on an immediate dispatcher: the old one ends first
        before?.cancel()
        job = scope.launch(block = block)
    }

    fun cancel() {
        job?.cancel()
        job = null
    }
}
