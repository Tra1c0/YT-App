package com.github.libretube.ui.yt.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtConsumptionRankerTest {
    private val now = 1_000L * 24 * 60 * 60 * 1000
    private val day = 24L * 60 * 60 * 1000

    private fun video(
        id: String,
        source: YtFeedSource = YtFeedSource.SUBSCRIPTIONS,
        rank: Int = 0,
        channelId: String? = "c$id",
        channelName: String? = "Name $id",
        title: String = "Video $id",
    ) = YtFeedItem(
        id = id,
        source = source,
        rank = rank,
        channelId = channelId,
        channelName = channelName,
        title = title,
        durationSec = 900,
        uploadedMs = now - 3 * day,
    )

    @Test
    fun `turning consumptionRanking off restores exact legacy ranking`() {
        val history = (1..8).map {
            YtWatchEntry("h$it", "Linux Kernel Tuning $it", channelKey = "fav", channelName = "TechLab", durationSec = 900, finished = true)
        }
        val profile = YtConsumptionRanker.buildProfile(history)
        val items = listOf(
            video("other", rank = 0, channelId = "other", title = "Random Vlog"),
            video("fav", rank = 12, channelId = "fav", channelName = "TechLab", title = "Linux Kernel Deep Dive"),
            video("chart", source = YtFeedSource.GAMING, rank = 0, channelId = "g1", title = "Unrelated Game"),
        )
        val rules = YtFeedRules.preset(YtIntent.BROWSE).copy(maxPerChannel = 0, channelGap = 0)
        val signals = YtFeedSignals(nowMs = now, consumption = profile)

        val fixed = YtFeedEngine.rank(items, rules, YtFeedPersonal(consumptionRanking = true), signals)
        assertEquals("fav", fixed.first().item.id)

        val legacy = YtFeedEngine.rank(items, rules, YtFeedPersonal(consumptionRanking = false), signals)
        val withoutConsumption = YtFeedEngine.rank(items, rules, YtFeedPersonal(consumptionRanking = true), YtFeedSignals(nowMs = now))
        assertEquals(withoutConsumption.map { it.item.id }, legacy.map { it.item.id })
    }

    @Test
    fun `accidental short clicks do not hijack channel affinity or related seeds`() {
        val history = listOf(
            YtWatchEntry("real1", "Rust Async Architecture", channelKey = "rustCh", channelName = "RustDev", durationSec = 1200, positionMs = 1_100_000, finished = true),
            YtWatchEntry("real2", "Rust Memory Layout", channelKey = "rustCh", channelName = "RustDev", durationSec = 1000, positionMs = 950_000, finished = true),
            YtWatchEntry("click1", "Clickbait Drama 1", channelKey = "spam", channelName = "Spam", durationSec = 1200, positionMs = 4_000),
            YtWatchEntry("click2", "Clickbait Drama 2", channelKey = "spam", channelName = "Spam", durationSec = 1200, positionMs = 6_000),
            YtWatchEntry("click3", "Clickbait Drama 3", channelKey = "spam", channelName = "Spam", durationSec = 1200, positionMs = 5_000),
        )
        val profile = YtConsumptionRanker.buildProfile(history)
        assertTrue(YtConsumptionRanker.channelScore(video("v1", channelId = "rustCh"), profile) > 0.5)
        assertEquals(0.0, YtConsumptionRanker.channelScore(video("v2", channelId = "spam"), profile), 0.001)

        val seeds = YtConsumptionRanker.pickRelatedSeeds(history, profile, round = 0)
        assertTrue(seeds.all { it.channelKey == "rustCh" })
        assertFalse(seeds.any { it.channelKey == "spam" })
    }

    @Test
    fun `channel name fallback works when uploaderUrl is missing`() {
        val history = (1..4).map {
            YtWatchEntry("t$it", "Takeout History $it", channelKey = null, channelName = "Kurzgesagt", durationSec = 600, finished = true)
        }
        val profile = YtConsumptionRanker.buildProfile(history)
        val candidate = video("k1", channelId = "UC_NEW", channelName = "Kurzgesagt")
        assertTrue(YtConsumptionRanker.channelScore(candidate, profile) > 0.7)
    }

    @Test
    fun `recurring watched topics lift matching videos from other channels`() {
        val history = listOf(
            YtWatchEntry("w1", "Homelab Proxmox Backup Guide", channelKey = "c1", durationSec = 900, finished = true),
            YtWatchEntry("w2", "Proxmox Networking Explained", channelKey = "c2", durationSec = 900, finished = true),
            YtWatchEntry("w3", "Proxmox Cluster Upgrade", channelKey = "c1", durationSec = 900, finished = true),
        )
        val profile = YtConsumptionRanker.buildProfile(history)
        val match = YtConsumptionRanker.topicMatch(video("m1", channelId = "unknown", title = "Best Proxmox Setup 2026"), profile)
        assertTrue(match != null && match.second > 0.2)
    }

    @Test
    fun `browse enables related and boosts subscriptions only when history exists`() {
        val browse = YtFeedRules.preset(YtIntent.BROWSE)
        assertEquals(0, YtConsumptionRanker.effectiveWeights(browse, YtConsumptionProfile()).weight(YtFeedSource.RELATED))

        val profile = YtConsumptionRanker.buildProfile(
            listOf(YtWatchEntry("w1", "Deep Dive", channelKey = "c1", durationSec = 900, finished = true)),
        )
        val adjusted = YtConsumptionRanker.effectiveWeights(browse, profile)
        assertEquals(7, adjusted.weight(YtFeedSource.SUBSCRIPTIONS))
        assertEquals(4, adjusted.weight(YtFeedSource.RELATED))

        // Explicit intents like SUBSCRIPTIONS or MUSIC are never altered
        val music = YtFeedRules.preset(YtIntent.MUSIC)
        assertEquals(music, YtConsumptionRanker.effectiveWeights(music, profile))
    }
}
