package com.github.libretube.ui.yt.mini

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtMiniPictureRulesTest {
    @Test
    fun theDockedPlayerHasItsDesign() {
        assertTrue(YtMiniPictureRules.drawsOver(onPage = true))
        assertTrue(YtMiniPictureRules.crops(onPage = true, mini = true))
        assertFalse(YtMiniPictureRules.crops(onPage = true, mini = false))
    }

    @Test
    fun aPictureInAnotherWindowIsWholeAndUncovered() {
        // picture-in-picture entered from the docked player: the page still counts as minimized
        assertFalse(YtMiniPictureRules.drawsOver(onPage = false))
        assertFalse(YtMiniPictureRules.crops(onPage = false, mini = true))
    }
}
