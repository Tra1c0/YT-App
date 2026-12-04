package com.github.libretube.util

import java.net.URI

/**
 * YT: which requests of the stream downloader carry the signed-in YouTube session (the cookies
 * of the account, YtAccount): only youtube.com hosts over https, never the media servers. A
 * Cookie header the extractor sets itself (the consent cookie) is kept and the session joins it.
 * Pure, for the JVM tests.
 */
object YtAccountCookies {
    private val HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")

    fun wanted(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (uri.scheme != "https") return false
        return uri.host?.lowercase() in HOSTS
    }

    /** The Cookie header: the request's own cookies first, then the session's. */
    fun merge(own: List<String>, session: String): String =
        (own.map { it.trim().trimEnd(';') } + session.trim().trimEnd(';'))
            .filter { it.isNotBlank() }
            .joinToString("; ")
}
