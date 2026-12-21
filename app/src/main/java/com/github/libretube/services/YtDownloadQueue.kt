package com.github.libretube.services

/**
 * YT: which downloads run, wait for a free place or were paused (DownloadService). "Waiting" and
 * "paused" used to be the same, so a paused download started again as soon as any download ended,
 * the paused one itself included.
 *
 * A download holds its place from [Ask.START] or [next] until [ended]: a paused one is still
 * writing its last chunk. Resumed in that time, its loop goes on, so a file never has two writers.
 */
class YtDownloadQueue(private val limit: Int) {
    /** What the service does after [ask]: start the loop, nothing yet, or nothing at all. */
    enum class Ask { START, WAITS, RUNS_ALREADY }

    private enum class State { RUNNING, WAITING, PAUSED }

    private val states = LinkedHashMap<Int, State>()
    private val loops = HashSet<Int>()
    private var holds = 0

    /** The user wants [id] to run. */
    @Synchronized
    fun ask(id: Int): Ask = when {
        id in loops -> {
            states[id] = State.RUNNING
            Ask.RUNS_ALREADY
        }

        loops.size < limit -> {
            begin(id)
            Ask.START
        }

        else -> {
            states[id] = State.WAITING
            Ask.WAITS
        }
    }

    @Synchronized
    fun isRunning(id: Int): Boolean = states[id] == State.RUNNING

    @Synchronized
    fun isPaused(id: Int): Boolean = states[id] == State.PAUSED

    @Synchronized
    fun pause(id: Int) {
        states[id] = State.PAUSED
    }

    /** Pauses all running and waiting downloads and returns them. */
    @Synchronized
    fun pauseAll(): List<Int> = states.filterValues { it != State.PAUSED }.keys.toList()
        .onEach { states[it] = State.PAUSED }

    /** [id] was cancelled for good; a loop still writing sees that it no longer runs. */
    @Synchronized
    fun remove(id: Int) {
        states.remove(id)
    }

    /** The loop of [id] has closed its file. */
    @Synchronized
    fun ended(id: Int, finished: Boolean) {
        loops.remove(id)
        when {
            finished -> states.remove(id)
            // resumed after the loop had seen the pause: it needs a new one
            states[id] == State.RUNNING -> states[id] = State.WAITING
        }
    }

    /** The next waiting download, now running, or null without one or without a free place. */
    @Synchronized
    fun next(): Int? {
        if (loops.size >= limit) return null
        return states.entries.firstOrNull { it.value == State.WAITING }?.key?.also { begin(it) }
    }

    /** Something is being prepared (streams loading): the service must not stop yet. */
    @Synchronized
    fun hold() {
        holds++
    }

    @Synchronized
    fun release() {
        holds--
    }

    val idle: Boolean
        @Synchronized get() = loops.isEmpty() && holds == 0

    private fun begin(id: Int) {
        states[id] = State.RUNNING
        loops += id
    }
}

/**
 * YT: tells a change to a metered network from the network the downloads were started on. The
 * system also reports the present network, once after every registration.
 */
class YtMeteredGuard(private var network: Any?) {
    /** True if downloads have to pause because [newNetwork] took over and is [metered]. */
    @Synchronized
    fun pauses(newNetwork: Any, metered: Boolean): Boolean {
        val changed = newNetwork != network
        network = newNetwork
        return changed && metered
    }
}
