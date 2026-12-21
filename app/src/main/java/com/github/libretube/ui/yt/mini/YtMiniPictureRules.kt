package com.github.libretube.ui.yt.mini

/**
 * YT: what a mini player design may do to the picture. Its shape and its layer over the picture
 * belong to the docked player on the page. Leaving the app moves the same view into the
 * picture-in-picture (or fullscreen) window while the page still counts as minimized: there the
 * picture is whole and uncovered.
 */
object YtMiniPictureRules {
    /** Whether the design's layer over the picture shows; [onPage]: the picture is on the page. */
    fun drawsOver(onPage: Boolean): Boolean = onPage

    /** Whether the picture fills the design's shape (cropped) instead of fitting its window. */
    fun crops(onPage: Boolean, mini: Boolean): Boolean = onPage && mini
}
