package com.github.libretube.util

import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException

class NewPipeDownloaderImpl : Downloader() {
    private val client = OkHttpClient.Builder()
        // YT: attach signed-in YouTube cookies per network hop so cross-host redirects never leak them
        .addNetworkInterceptor(YtAccountCookies.networkInterceptor(::accountSession))
        .build()

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val httpMethod = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val requestBuilder = okhttp3.Request.Builder()
            .method(httpMethod, dataToSend?.toRequestBody())
            .url(url)
            .addHeader("User-Agent", USER_AGENT)

        for ((headerKey, headerValues) in headers) {
            requestBuilder.removeHeader(headerKey)
            for (headerValue in headerValues) {
                requestBuilder.addHeader(headerKey, headerValue)
            }
        }
        val response = client.newCall(requestBuilder.build()).execute()

        return when (response.code) {
            429 -> {
                response.close()
                throw ReCaptchaException("reCaptcha Challenge requested", url)
            }

            else -> {
                val responseBodyToReturn = response.body.string()
                Response(
                    response.code,
                    response.message,
                    response.headers.toMultimap(),
                    responseBodyToReturn,
                    response.request.url.toString()
                )
            }
        }
    }

    /** YT: the account's cookies, decrypted at most once a minute (the Keystore is slow). */
    private fun accountSession(): String? {
        if (!com.github.libretube.ui.yt.account.YtAccount.signedIn) return null
        val now = android.os.SystemClock.elapsedRealtime()
        cachedSession?.let { if (now - cachedAt < SESSION_CACHE_MS) return it }
        val session = runCatching { com.github.libretube.ui.yt.account.YtAccount.session() }.getOrNull()?.takeIf { it.isNotBlank() }
        cachedSession = session
        cachedAt = now
        return session
    }

    companion object {
        private const val SESSION_CACHE_MS = 60_000L

        @Volatile private var cachedSession: String? = null
        @Volatile private var cachedAt = 0L

        /** YT: drop the cached session immediately on sign-out or session reset. */
        fun clearAccountSessionCache() {
            cachedSession = null
            cachedAt = 0L
        }

        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:135.0) Gecko/20100101 Firefox/135.0"
    }
}