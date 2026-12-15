package com.github.libretube.ui.yt.feed

import kotlin.math.exp
import kotlin.math.ln

/**
 * One watch-history entry with local consumption depth, pure so it is tested on the JVM.
 * [channelKey] is the channel id when known, else the channel name.
 */
data class YtWatchEntry(
    val videoId: String,
    val title: String,
    val channelKey: String? = null,
    val channelName: String? = null,
    val durationSec: Long = 0L,
    val positionMs: Long? = null,
    val finished: Boolean = false,
    val hearted: Boolean = false,
    val isShort: Boolean = false,
)

/**
 * Consumption profile derived locally from watch history, watch positions, seen ledger and hearts.
 * Used only when [YtFeedPersonal.consumptionRanking] is on; turning that switch off restores the
 * legacy ranking completely.
 */
data class YtConsumptionProfile(
    val channelAffinity: Map<String, Double> = emptyMap(),
    val channelNameAffinity: Map<String, Double> = emptyMap(),
    val keywordAffinity: Map<String, Double> = emptyMap(),
    val watchedVideos: Int = 0,
) {
    val hasHistory: Boolean get() = watchedVideos > 0 && (channelAffinity.isNotEmpty() || channelNameAffinity.isNotEmpty())
}

/**
 * YT: reversible consumption-aware ranking helpers.
 *
 * Fixes why the home feed drifted away from what the user actually consumes:
 * 1. Weights channels by real watch completion & recency (ignoring accidental short clicks) and
 *    falls back to normalized channel names when uploaderUrl is missing.
 * 2. Replaces the tiny 0.5-capped channel boost with a stronger logarithmic affinity curve.
 * 3. Extracts recurring topic keywords from genuinely watched titles to lift matching videos across
 *    subscriptions, related videos and charts.
 * 4. Picks related-video seeds from frequently & deeply watched content instead of blindly using
 *    the last 2 clicks, and activates RELATED alongside a higher SUBSCRIPTIONS weight in the
 *    default Browse preset when watch history exists.
 */
object YtConsumptionRanker {
    private const val MIN_AFFINITY = 1.4
    private const val MAX_CHANNEL_BOOST = 1.85
    private const val MAX_KEYWORD_BOOST = 0.75
    private const val MAX_KEYWORDS = 32
    private const val RECENCY_HALF_STEPS = 25.0
    private const val MIN_WATCH_WEIGHT_FOR_TOPIC = 0.8
    private const val MIN_KEYWORD_VIDEOS = 2

    private val WORD_SPLIT = Regex("[^\\p{L}\\p{N}]+")

    private val STOPWORDS = setOf(
        // German
        "aber", "alle", "allem", "allen", "aller", "alles", "also", "auch", "beim", "dann", "dass",
        "dein", "deine", "deinem", "deinen", "deiner", "dem", "denn", "diese", "diesem", "diesen",
        "dieser", "dieses", "doch", "dort", "durch", "eine", "einem", "einen", "einer", "eines",
        "einfach", "endlich", "erst", "etwas", "euch", "euer", "folge", "ganz", "gegen", "geht",
        "gibt", "gute", "haben", "halt", "heute", "hier", "immer", "jetzt", "kann", "kein", "keine",
        "keinen", "kommen", "kommt", "krass", "lassen", "live", "macht", "mehr", "mein", "meine",
        "meinem", "meinen", "meiner", "mich", "muss", "nach", "neue", "neuen", "neuer", "neues",
        "nicht", "noch", "oder", "ohne", "official", "part", "schon", "sehr", "sein", "seine",
        "seinen", "seiner", "sich", "sind", "teil", "test", "uber", "ueber", "unser", "unsere",
        "unter", "video", "videos", "viel", "viele", "vielleicht", "vom", "wann", "waren", "warum",
        "weil", "weiter", "welt", "wenn", "werden", "wieder", "wieso", "wird", "wirklich", "wissen",
        "woche", "wollte", "wurde", "zeig", "zeigt", "zeit", "zum", "zur",
        // English
        "about", "after", "again", "against", "almost", "also", "always", "another", "around",
        "back", "because", "been", "before", "being", "best", "better", "between", "both", "came",
        "channel", "clip", "come", "could", "daily", "does", "done", "dont", "down", "each",
        "episode", "even", "ever", "every", "first", "from", "full", "gave", "gets", "getting",
        "give", "going", "good", "great", "have", "here", "high", "home", "into", "just", "keep",
        "know", "last", "late", "latest", "like", "little", "long", "look", "made", "make", "making",
        "many", "more", "most", "much", "must", "need", "never", "news", "next", "only", "other",
        "over", "people", "play", "really", "right", "said", "same", "season", "should", "show",
        "since", "some", "something", "still", "stop", "story", "stream", "such", "take", "talk",
        "than", "that", "their", "them", "then", "there", "these", "they", "thing", "things",
        "think", "this", "those", "time", "today", "told", "took", "trailer", "true", "turn",
        "under", "until", "update", "very", "want", "watch", "watching", "week", "well", "were",
        "what", "when", "where", "which", "while", "will", "with", "without", "work", "world",
        "would", "year", "years", "your", "youtube",
    )

    /** Watch-depth weight for a single history entry: deeply watched counts strongly, accidental clicks barely count. */
    fun watchWeight(entry: YtWatchEntry): Double {
        val base = when {
            entry.finished -> 1.5
            entry.positionMs != null && entry.durationSec > 0L -> {
                val share = (entry.positionMs / 1000.0 / entry.durationSec).coerceIn(0.0, 1.0)
                when {
                    share >= 0.75 -> 1.5
                    share >= 0.20 || entry.positionMs >= 60_000L -> 1.0
                    share < 0.10 && entry.positionMs < 30_000L -> 0.15
                    else -> 0.5
                }
            }
            entry.positionMs != null -> if (entry.positionMs >= 60_000L) 1.0 else if (entry.positionMs < 30_000L) 0.15 else 0.5
            // No stored watch position (e.g. imported Takeout history): treat as normal watch
            else -> 0.8
        }
        return base + if (entry.hearted) 0.8 else 0.0
    }

    /** Builds a local consumption profile from [history] (oldest first, as WatchHistoryDao.getAll returns). */
    fun buildProfile(history: List<YtWatchEntry>): YtConsumptionProfile {
        if (history.isEmpty()) return YtConsumptionProfile()
        val channelScores = HashMap<String, Double>()
        val nameScores = HashMap<String, Double>()
        val wordWeights = HashMap<String, Double>()
        val wordVideoCount = HashMap<String, Int>()
        val wordDisplay = HashMap<String, String>()
        var meaningfulCount = 0

        val total = history.size
        history.forEachIndexed { index, entry ->
            val depth = watchWeight(entry)
            // index = total - 1 is newest (age = 0)
            val age = (total - 1 - index).coerceAtLeast(0)
            val recency = 0.35 + 0.65 * exp(-age / RECENCY_HALF_STEPS)
            val weight = depth * recency
            if (depth >= 0.5) meaningfulCount++

            val key = entry.channelKey?.takeIf { it.isNotBlank() }
            if (key != null) {
                channelScores[key] = (channelScores[key] ?: 0.0) + weight
            }
            val foldedName = foldName(entry.channelName)
            if (foldedName != null) {
                nameScores[foldedName] = (nameScores[foldedName] ?: 0.0) + weight
            }

            if (depth >= MIN_WATCH_WEIGHT_FOR_TOPIC && entry.title.isNotBlank()) {
                val seenInTitle = HashSet<String>()
                for (raw in WORD_SPLIT.split(entry.title)) {
                    val folded = YtFeedTopics.fold(raw)
                    if (folded.length < 4 || folded in STOPWORDS || folded.all { it.isDigit() }) continue
                    if (!seenInTitle.add(folded)) continue
                    wordWeights[folded] = (wordWeights[folded] ?: 0.0) + weight
                    wordVideoCount[folded] = (wordVideoCount[folded] ?: 0) + 1
                    wordDisplay.putIfAbsent(folded, raw.trim())
                }
            }
        }

        val keywords = wordWeights.entries
            .filter { (word, _) -> (wordVideoCount[word] ?: 0) >= MIN_KEYWORD_VIDEOS }
            .sortedByDescending { it.value }
            .take(MAX_KEYWORDS)
            .associate { (word, score) -> (wordDisplay[word] ?: word) to score }

        return YtConsumptionProfile(
            channelAffinity = channelScores,
            channelNameAffinity = nameScores,
            keywordAffinity = keywords,
            watchedVideos = meaningfulCount,
        )
    }

    /** Affinity for [item]'s channel, falling back from channelId to normalized channelName. */
    fun channelAffinityOf(item: YtFeedItem, profile: YtConsumptionProfile): Double {
        val byKey = item.channelKey?.let { profile.channelAffinity[it] } ?: 0.0
        val byName = foldName(item.channelName)?.let { profile.channelNameAffinity[it] } ?: 0.0
        return maxOf(byKey, byName)
    }

    /** Additive score boost for a frequently watched channel (0 if below [MIN_AFFINITY]). */
    fun channelScore(item: YtFeedItem, profile: YtConsumptionProfile): Double {
        val affinity = channelAffinityOf(item, profile)
        if (affinity < MIN_AFFINITY) return 0.0
        return (0.48 * ln(1.0 + affinity)).coerceAtMost(MAX_CHANNEL_BOOST)
    }

    /** Best organically consumed keyword matching [item.title], with its score boost (null if none). */
    fun topicMatch(item: YtFeedItem, profile: YtConsumptionProfile): Pair<String, Double>? {
        if (profile.keywordAffinity.isEmpty() || item.title.isBlank()) return null
        var bestWord: String? = null
        var bestWeight = 0.0
        for ((word, weight) in profile.keywordAffinity) {
            if (weight > bestWeight && YtFeedTopics.matches(item.title, word)) {
                bestWord = word
                bestWeight = weight
            }
        }
        val match = bestWord ?: return null
        val boost = (0.24 * ln(1.0 + bestWeight)).coerceAtMost(MAX_KEYWORD_BOOST)
        return match to boost
    }

    /**
     * Adjusts untouched default Browse weights when real watch history exists so subscriptions and
     * related videos dominate instead of 50% generic charts. Never overrides custom user weights or
     * other intents (Subscriptions, Music, Learn).
     */
    fun effectiveWeights(rules: YtFeedRules, profile: YtConsumptionProfile): YtFeedRules {
        if (!profile.hasHistory) return rules
        if (rules.onlyMusic || rules.onlyLearning) return rules
        val isDefaultBrowseMix =
            rules.weight(YtFeedSource.SUBSCRIPTIONS) == 4 &&
                rules.weight(YtFeedSource.RELATED) == 0 &&
                rules.weight(YtFeedSource.MUSIC) == 1 &&
                rules.weight(YtFeedSource.PODCASTS) == 1 &&
                rules.weight(YtFeedSource.TRAILERS) == 1 &&
                rules.weight(YtFeedSource.GAMING) == 1
        if (!isDefaultBrowseMix) return rules
        return rules
            .withWeight(YtFeedSource.SUBSCRIPTIONS, 7)
            .withWeight(YtFeedSource.RELATED, 4)
    }

    /**
     * Picks up to [count] diverse watch-history seeds for RELATED lookups from genuinely watched
     * videos weighted by watch depth, recency and channel affinity, rotating on pull-to-refresh.
     */
    fun pickRelatedSeeds(
        history: List<YtWatchEntry>,
        profile: YtConsumptionProfile,
        round: Int,
        count: Int = 3,
        poolSize: Int = 18,
    ): List<YtWatchEntry> {
        val eligible = history.filter { !it.isShort && it.videoId.isNotBlank() }
        if (eligible.isEmpty()) return emptyList()
        val total = eligible.size
        val scored = eligible.mapIndexedNotNull { index, entry ->
            val depth = watchWeight(entry)
            if (depth < 0.5) return@mapIndexedNotNull null
            val age = (total - 1 - index).coerceAtLeast(0)
            val recency = 0.4 + 0.6 * exp(-age / RECENCY_HALF_STEPS)
            val chAff = maxOf(
                entry.channelKey?.let { profile.channelAffinity[it] } ?: 0.0,
                foldName(entry.channelName)?.let { profile.channelNameAffinity[it] } ?: 0.0,
            )
            val score = depth * recency * (1.0 + 0.35 * ln(1.0 + chAff))
            entry to score
        }.sortedByDescending { it.second }

        // Keep at most 2 seeds per channel so related videos cover multiple favorite creators
        val perChannel = HashMap<String, Int>()
        val pool = ArrayList<YtWatchEntry>(poolSize)
        val seenIds = HashSet<String>()
        for ((entry, _) in scored) {
            if (!seenIds.add(entry.videoId)) continue
            val ch = entry.channelKey ?: foldName(entry.channelName) ?: entry.videoId
            val used = perChannel[ch] ?: 0
            if (used >= 2) continue
            perChannel[ch] = used + 1
            pool += entry
            if (pool.size >= poolSize) break
        }
        return YtRotation.window(pool, round, count)
    }

    private fun foldName(name: String?): String? =
        name?.trim()?.takeIf { it.isNotEmpty() }?.let { YtFeedTopics.fold(it) }
}
