package com.github.libretube.api.poToken

import android.webkit.CookieManager
import com.github.libretube.LibreTubeApp

/** The PoTokens of the app, made by [PoTokenWebView]. */
object PoTokenGenerator {
    val supportsWebView by lazy { runCatching { CookieManager.getInstance() }.isSuccess }

    val tokens = YtPoTokens { PoTokenWebView.newPoTokenGenerator(LibreTubeApp.instance) }
}
