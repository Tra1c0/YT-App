package com.github.libretube.ui.yt.feed

import com.github.libretube.ui.yt.account.parseViewCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtConsumptionRankerTest {
    private val now = 1_000L * 24 * 60 * 60 * 1000
    private val hour = 60L * 60 * 1000
    private val day = 24L * hour

    private fun video(
        id: String,
        source: YtFeedSource = YtFeedSource.SUBSCRIPTIONS,
        rank: Int = 0,
        channelId: String? = "c$id",
        channelName: String? = "Name $id",
        title: String = "Video $id",
        description: String = "",
        durationSec: Long = 900,
        uploadedMs: Long = now - 3 * day,
        views: Long = 10_000,
    ) = YtFeedItem(
        id = id,
        source = source,
        rank = rank,
        channelId = channelId,
        channelName = channelName,
        title = title,
        description = description,
        durationSec = durationSec,
        uploadedMs = uploadedMs,
        views = views,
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
    fun `accidental short clicks penalise clickbait channels instead of boosting them`() {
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
        assertTrue(YtConsumptionRanker.channelPenaltyOf(video("v2", channelId = "spam"), profile) > 0.25)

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
    fun `recurring watched topics, short acronyms and bigrams lift matching videos`() {
        val history = listOf(
            YtWatchEntry("w1", "Unreal Engine 5 KI NPCs in Proxmox", channelKey = "c1", durationSec = 900, finished = true),
            YtWatchEntry("w2", "Unreal Engine Lighting & F1 Telemetry", channelKey = "c2", durationSec = 900, finished = true),
            YtWatchEntry("w3", "Local KI & F1 Aerodynamics Explained", channelKey = "c1", durationSec = 900, finished = true),
        )
        val profile = YtConsumptionRanker.buildProfile(history)

        // Bigram match
        val ueMatch = YtConsumptionRanker.topicMatch(video("m1", channelId = "unknown", title = "Unreal Engine Performance Guide"), profile)
        assertTrue(ueMatch != null && ueMatch.second > 0.3)

        // Short acronym match ("KI" and "F1") with exact word boundaries ("KI" must NOT match "Kino")
        val kiMatch = YtConsumptionRanker.topicMatch(video("m2", channelId = "unknown", title = "Neue KI Modelle lokal testen"), profile)
        assertTrue(kiMatch != null && kiMatch.second > 0.2)
        val falsePositive = YtConsumptionRanker.topicMatch(video("m3", channelId = "unknown", title = "Kino Programm und Kinderfilm"), profile)
        assertEquals(null, falsePositive)

        // Auto-topic discovery queries prefer strong recurring phrases/topics
        val queries = YtConsumptionRanker.pickAutoTopicQueries(profile, round = 0)
        assertTrue(queries.isNotEmpty())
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

    @Test
    fun `community view velocity and channel outlier surface breakout hits`() {
        val profile = YtConsumptionRanker.buildProfile(
            listOf(YtWatchEntry("h1", "Audio Engineering", channelKey = "other", durationSec = 900, finished = true)),
        )
        val items = listOf(
            video("norm1", channelId = "indie", title = "Regular Upload 1", views = 4_000, uploadedMs = now - 5 * day),
            video("norm2", channelId = "indie", title = "Regular Upload 2", views = 5_000, uploadedMs = now - 4 * day),
            video("hit", channelId = "indie", title = "Breakout Masterpiece", views = 65_000, uploadedMs = now - 4 * hour),
            video("stale", channelId = "big", title = "Old Upload", views = 65_000, uploadedMs = now - 400 * day),
        )
        val ctx = YtConsumptionRanker.buildFeedContext(items, now)
        val hitScore = YtConsumptionRanker.communityScore(items[2], ctx, profile)
        val normScore = YtConsumptionRanker.communityScore(items[0], ctx, profile)
        val staleScore = YtConsumptionRanker.communityScore(items[3], ctx, profile)

        assertTrue(hitScore.isCommunityHit)
        assertTrue(hitScore.boost > normScore.boost + 0.3)
        assertTrue(hitScore.boost > staleScore.boost + 0.3)
    }

    @Test
    fun `impression fatigue demotes videos shown repeatedly without clicks`() {
        val history = (1..3).map {
            YtWatchEntry("h$it", "Linux Server $it", channelKey = "c1", durationSec = 900, finished = true)
        }
        val profile = YtConsumptionRanker.buildProfile(history)
        val ignored = video("ignored", rank = 0, channelId = "c2", title = "Ignored Video", uploadedMs = now - 2 * day)
        val fresh = video("fresh", rank = 1, channelId = "c3", title = "Fresh Video", uploadedMs = now - 2 * day)
        val seen = YtSeenMemory(
            listOf(
                YtSeenRefresh(now - 3 * hour, listOf(YtSeen("ignored", "Name c2", "Ignored Video"))),
                YtSeenRefresh(now - 2 * hour, listOf(YtSeen("ignored", "Name c2", "Ignored Video"))),
                YtSeenRefresh(now - 1 * hour, listOf(YtSeen("ignored", "Name c2", "Ignored Video"))),
            ),
        )
        assertEquals(3, seen.appearances(ignored))
        assertEquals(0, seen.appearances(fresh))

        val rules = YtFeedRules.preset(YtIntent.BROWSE).copy(maxPerChannel = 0, channelGap = 0)
        val ranked = YtFeedEngine.rank(
            listOf(ignored, fresh),
            rules,
            YtFeedPersonal(consumptionRanking = true),
            YtFeedSignals(nowMs = now, seen = seen, consumption = profile),
        )
        assertEquals("fresh", ranked.first().item.id)
    }

    @Test
    fun `zero-affinity charts are dynamically muted and 80-20 exploration surfaces quality discoveries`() {
        val history = (1..6).map {
            YtWatchEntry("h$it", "Proxmox Homelab Guide $it", channelKey = "lab", channelName = "LabTV", durationSec = 1200, finished = true)
        }
        val profile = YtConsumptionRanker.buildProfile(history)
        val items = listOf(
            video("s1", source = YtFeedSource.SUBSCRIPTIONS, channelId = "lab", channelName = "LabTV", title = "Proxmox Backup"),
            video("s2", source = YtFeedSource.SUBSCRIPTIONS, channelId = "sub2", title = "Regular Sub 2"),
            video("s3", source = YtFeedSource.SUBSCRIPTIONS, channelId = "sub3", title = "Regular Sub 3"),
            video("s4", source = YtFeedSource.SUBSCRIPTIONS, channelId = "sub4", title = "Regular Sub 4"),
            video("disc", source = YtFeedSource.RELATED, channelId = "newCreator", title = "Proxmox Cluster Deep Dive", views = 80_000, uploadedMs = now - 6 * hour),
            video("junk", source = YtFeedSource.GAMING, channelId = "g1", title = "Random Minecraft Let's Play"),
        )
        val rules = YtFeedRules.preset(YtIntent.BROWSE).copy(maxPerChannel = 0, channelGap = 0)
        val ranked = YtFeedEngine.rank(
            items,
            rules,
            YtFeedPersonal(consumptionRanking = true),
            YtFeedSignals(nowMs = now, consumption = profile),
        )
        val ids = ranked.map { it.item.id }
        // Unrelated gaming chart has zero affinity -> dynamically muted!
        assertFalse("junk" in ids)
        // Favorite channel is first, and the quality discovery video is kept near the top!
        assertEquals("s1", ids.first())
        assertTrue("disc" in ids.take(5))
    }

    @Test
    fun `clickbait guard dampens unknown ALL-CAPS spam but spares loved creators`() {
        val history = (1..5).map {
            YtWatchEntry("h$it", "MY LOVED CREATOR VIDEO $it", channelKey = "loved", durationSec = 900, finished = true)
        }
        val profile = YtConsumptionRanker.buildProfile(history)
        val loved = video("v1", channelId = "loved", title = "THIS CHANGED EVERYTHING FOREVER!!!", views = 10_000)
        val stranger = video("v2", channelId = "stranger", title = "THIS CHANGED EVERYTHING FOREVER!!!", views = 10_000)
        val ctx = YtConsumptionRanker.buildFeedContext(listOf(loved, stranger), now)

        val lovedScore = YtConsumptionRanker.communityScore(loved, ctx, profile).boost
        val strangerScore = YtConsumptionRanker.communityScore(stranger, ctx, profile).boost
        assertTrue(lovedScore > strangerScore + 0.15)
    }

    @Test
    fun `learned video duration preference rewards matching length`() {
        val history = (1..5).map {
            YtWatchEntry("h$it", "Deep Documentary $it", channelKey = "doc", durationSec = 1800, finished = true)
        }
        val profile = YtConsumptionRanker.buildProfile(history)
        val fit = YtConsumptionRanker.lengthFitScore(video("v1", durationSec = 1700), profile)
        val mismatch = YtConsumptionRanker.lengthFitScore(video("v2", durationSec = 90), profile)
        assertTrue(fit > 0.05)
        assertTrue(fit > mismatch)
    }

    @Test
    fun `parseViewCount handles German and English compact numbers`() {
        assertEquals(1_200_000L, parseViewCount("1,2 Mio. Aufrufe"))
        assertEquals(850_000L, parseViewCount("850 Tsd. Aufrufe"))
        assertEquals(45_000L, parseViewCount("45K views"))
        assertEquals(12_345L, parseViewCount("12.345 Aufrufe"))
        assertEquals(2_500_000L, parseViewCount("2.5M views"))
        assertEquals(null, parseViewCount("No views"))
    }

    @Test
    fun `custom YtRankingConfig controls channel boost cap and affinity threshold`() {
        val history = (1..4).map {
            YtWatchEntry("h$it", "Rust Compiler Internals $it", channelKey = "rust", durationSec = 900, finished = true)
        }
        val profile = YtConsumptionRanker.buildProfile(history)
        val item = video("v1", channelKey = "rust")

        val strict = YtRankingConfig(minAffinity = 100.0)
        assertEquals(0.0, YtConsumptionRanker.channelScore(item, profile, strict), 1e-6)

        val capped = YtRankingConfig(minAffinity = 0.5, maxChannelBoost = 0.25)
        assertEquals(0.25, YtConsumptionRanker.channelScore(item, profile, capped), 1e-6)
    }
}
