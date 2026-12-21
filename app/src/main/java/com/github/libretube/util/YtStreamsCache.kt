package com.github.libretube.util

/**
 * YT: what was loaded for the last [limit] videos, for [ttlMs]. YouTube binds stream urls to the
 * internet address that asked for them, so an entry only counts on the network it came from.
 */
class YtStreamsCache<T : Any>(private val limit: Int, private val ttlMs: Long, private val now: () -> Long) {
    private class Entry<T>(val value: T, val network: Any?, val at: Long)

    private val entries = LinkedHashMap<String, Entry<T>>(8, 0.75f, true)

    @Synchronized
    fun get(videoId: String, network: Any?): T? {
        val entry = entries[videoId] ?: return null
        if (now() - entry.at in 0..ttlMs && entry.network == network) return entry.value
        entries.remove(videoId)
        return null
    }

    @Synchronized
    fun put(videoId: String, network: Any?, value: T) {
        entries[videoId] = Entry(value, network, now())
        while (entries.size > limit) entries.remove(entries.keys.first())
    }

    @Synchronized
    fun forget(videoId: String) {
        entries.remove(videoId)
    }
}
