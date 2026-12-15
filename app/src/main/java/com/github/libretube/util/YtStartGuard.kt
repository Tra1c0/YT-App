package com.github.libretube.util

import android.util.Log
import com.github.libretube.BuildConfig
import kotlinx.coroutines.CancellationException

/**
 * YT: keeps one failing YT part from crashing the app at every start in release builds. Each YT
 * call in the app's and the main activity's onCreate runs through [ytStart]; a non-fatal exception
 * is logged and remembered (in memory, for the diagnosis line "Start") and the start goes on.
 * Fatal JVM [Error]s and coroutine [CancellationException]s are never swallowed; debug builds
 * fail fast so startup bugs are surfaced immediately.
 */
object YtStartGuard {
    private const val TAG = "YtStartGuard"

    /** What was remembered of one failed part. */
    data class Failure(val part: String, val type: String, val message: String?)

    /** Pure record-keeping: the newest [max] failures, a bounded list. */
    class Record(private val max: Int = MAX) {
        private val items = ArrayList<Failure>()

        @Synchronized
        fun add(part: String, error: Throwable) {
            items.add(Failure(part, error.javaClass.simpleName.ifEmpty { error.javaClass.name }, error.message?.take(120)))
            while (items.size > max) items.removeAt(0)
        }

        @Synchronized
        fun failures(): List<Failure> = items.toList()

        /** "ok", or one entry per failed part: "part (Type: message)". */
        @Synchronized
        fun describe(): String =
            if (items.isEmpty()) "ok" else items.joinToString("; ") { f ->
                "${f.part} (${f.type}${f.message?.let { ": $it" }.orEmpty()})"
            }
    }

    const val MAX = 20

    val record = Record()

    /** In debug builds, rethrow startup exceptions instead of hiding them. */
    @Volatile
    var failFast: Boolean = BuildConfig.DEBUG

    fun failed(part: String, error: Throwable) {
        runCatching { Log.e(TAG, "start part failed: $part", error) }
        record.add(part, error)
    }

    fun diagnosis(): String = record.describe()
}

/**
 * Runs [block] (one YT part of the start). Fatal [Error]s and [CancellationException] always
 * propagate; other exceptions are recorded and swallowed in release builds, or rethrown when
 * [YtStartGuard.failFast] is true.
 */
inline fun ytStart(part: String, block: () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        YtStartGuard.failed(part, e)
        if (YtStartGuard.failFast) throw e
    }
}
