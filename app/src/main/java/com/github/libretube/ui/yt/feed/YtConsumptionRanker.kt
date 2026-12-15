package com.github.libretube.ui.yt.feed

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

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
    val channelPenalty: Map<String, Double> = emptyMap(),
    val channelNamePenalty: Map<String, Double> = emptyMap(),
    val channelCompletion: Map<String, Double> = emptyMap(),
    val keywordAffinity: Map<String, Double> = emptyMap(),
    val preferredLogDuration: Double? = null,
    val preferredLogSpread: Double = 0.85,
    val watchedVideos: Int = 0,
) {
    val hasHistory: Boolean
        get() = watchedVideos > 0 && (
            channelAffinity.isNotEmpty() ||
                channelNameAffinity.isNotEmpty() ||
                keywordAffinity.isNotEmpty()
            )
}

/**
 * Batch-level statistics computed once per feed ranking pass from the candidate pool so every
 * video can be judged by external community momentum, channel-relative outlier performance,
 * and corpus-wide term distinctiveness (IDF) without extra network calls.
 */
data class YtFeedContext(
    val nowMs: Long,
    val channelMedianViews: Map<String, Long> = emptyMap(),
    val sourceMedianViews: Map<YtFeedSource, Long> = emptyMap(),
    val termDocFreq: Map<String, Int> = emptyMap(),
    val corpusSize: Int = 0,
)

/** Result of evaluating a candidate video's external community quality. */
data class YtCommunityScore(
    val boost: Double = 0.0,
    val isCommunityHit: Boolean = false,
)

/**
 * YT: reversible consumption-aware & community-informed ranking engine (v2).
 *
 * Combines personal consumption signals with external community & logical quality cues:
 * 1. Positive + negative watch depth: deeply watched & hearted videos build strong affinity;
 *    fast bounces (<10% & <30s) subtract affinity and penalise repeat clickbait channels.
 * 2. Per-channel completion quality: creators you finish outrank creators you abandon early.
 * 3. Rich topic extraction: preserves domain acronyms (KI, AI, F1, LLM, GTA, CPU...), extracts
 *    2-word bigrams ("Unreal Engine", "Elden Ring"), applies corpus IDF weighting and matches
 *    both titles and short descriptions with diminishing multi-hit accumulation.
 * 4. External community signals: view velocity (views/hour since upload), channel-relative
 *    outlier detection ("breakout hit"), and an adaptive ALL-CAPS clickbait guard that never
 *    penalises channels the user genuinely watches.
 * 5. Smooth freshness & aging decay + learned preferred video length + impression fatigue for
 *    videos shown repeatedly on top without being clicked.
 * 6. Dynamic suppression of zero-affinity chart categories in default Browse + score-first
 *    unified ranking with an 80/20 discovery interleave to prevent filter bubbles.
 */
/**
 * Typed configuration for [YtConsumptionRanker] thresholds, caps, and recency decay.
 * Centralizes tuning parameters so they are documented, inspectable, and testable.
 */
data class YtRankingConfig(
    val minAffinity: Double = 1.35,
    val maxChannelBoost: Double = 1.85,
    val maxChannelPenalty: Double = 0.85,
    val maxKeywordBoost: Double = 0.95,
    val maxKeywords: Int = 48,
    val recencyHalfSteps: Double = 25.0,
    val minWatchWeightForTopic: Double = 0.8,
    val minKeywordVideos: Int = 2,
) {
    companion object {
        val DEFAULT = YtRankingConfig()
    }
}

object YtConsumptionRanker {
    private const val HOUR_MS = 3_600_000.0
    private const val DAY_HOURS = 24.0

    private val WORD_SPLIT = Regex("[^\\p{L}\\p{N}]+")

    private val CHART_SOURCES = setOf(
        YtFeedSource.MUSIC,
        YtFeedSource.PODCASTS,
        YtFeedSource.TRAILERS,
        YtFeedSource.GAMING,
    )

    private val SHORT_STOPWORDS = setOf(
        // Generic 2-3 letter noise (English, German, media labels)
        "4k", "8k", "hd", "tv", "vs", "ft", "dj", "ep", "pt", "ii", "iii", "iv",
        "of", "in", "on", "to", "by", "am", "pm", "no", "my", "or", "an", "as",
        "at", "be", "do", "go", "if", "is", "it", "so", "up", "us", "we", "im",
        "zu", "ab", "um", "es", "er", "du", "ja", "ok", "de", "en", "uk", "eu",
        "the", "and", "for", "you", "all", "not", "out", "now", "how", "why",
        "top", "end", "old", "big", "day", "one", "two", "new", "was", "are",
        "but", "can", "get", "got", "has", "had", "his", "her", "its", "let",
        "our", "own", "say", "see", "too", "use", "way", "who", "der", "die",
        "das", "und", "mit", "von", "fur", "ein", "ist", "ich", "wir", "ihr",
        "sie", "man", "wer", "wie", "wo", "mal", "nur", "auf", "aus", "bei",
        "bis", "vor", "hin", "tag", "uhr", "neu", "alt", "gut", "lol", "omg",
        "wtf", "pov", "irl", "faq", "pro", "max", "sub", "vid", "raw",
    )

    private val STOPWORDS = setOf(
        // German
        "aber", "alle", "allem", "allen", "aller", "alles", "also", "auch", "beim", "dann", "dass",
        "dein", "deine", "deinem", "deinen", "deiner", "dem", "denn", "deutsch", "deutsche",
        "diese", "diesem", "diesen", "dieser", "dieses", "doch", "dort", "durch", "eine", "einem",
        "einen", "einer", "eines", "einfach", "endlich", "erst", "etwas", "euch", "euer", "folge",
        "ganz", "gegen", "geht", "gibt", "gute", "haben", "halt", "heute", "hier", "immer", "jetzt",
        "kann", "kein", "keine", "keinen", "kommen", "kommt", "krass", "lassen", "live", "macht",
        "mehr", "mein", "meine", "meinem", "meinen", "meiner", "mich", "muss", "nach", "neue",
        "neuen", "neuer", "neues", "nicht", "noch", "oder", "ohne", "official", "part", "schon",
        "sehr", "sein", "seine", "seinen", "seiner", "sich", "sind", "teil", "test", "uber", "ueber",
        "unser", "unsere", "unter", "video", "videos", "viel", "viele", "vielleicht", "vom", "wann",
        "waren", "warum", "weil", "weiter", "welt", "wenn", "werden", "wieder", "wieso", "wird",
        "wirklich", "wissen", "woche", "wollte", "wurde", "zeig", "zeigt", "zeit", "zum", "zur",
        // English & generic YouTube filler
        "about", "after", "again", "against", "almost", "also", "always", "another", "around",
        "back", "because", "been", "before", "being", "best", "better", "between", "both", "came",
        "channel", "clip", "clips", "come", "could", "daily", "does", "done", "dont", "down",
        "each", "episode", "even", "ever", "every", "first", "from", "full", "gave", "gets",
        "getting", "give", "going", "good", "great", "have", "here", "high", "home", "into",
        "just", "keep", "know", "last", "late", "latest", "like", "little", "long", "look",
        "made", "make", "making", "many", "more", "most", "much", "must", "need", "never", "news",
        "next", "only", "other", "over", "people", "play", "reaction", "reactions", "really",
        "review", "right", "said", "same", "season", "shorts", "should", "show", "since", "some",
        "something", "still", "stop", "story", "stream", "such", "take", "talk", "than", "that",
        "their", "them", "then", "there", "these", "they", "thing", "things", "think", "this",
        "those", "tierlist", "time", "today", "told", "took", "trailer", "true", "turn", "under",
        "until", "update", "very", "want", "watch", "watching", "week", "well", "were", "what",
        "when", "where", "which", "while", "will", "with", "without", "work", "world", "would",
        "year", "years", "your", "youtube",
    )

    /**
     * Watch-depth weight for a single history entry:
     * - Deeply watched / finished videos score strongly positive (+1.2 to +2.3 with heart).
     * - Fast bounces (<10% AND <30s, not finished, not hearted) return a NEGATIVE weight (-0.35)
     *   so accidental clicks and clickbait actively push channels down instead of up.
     */
    fun watchWeight(entry: YtWatchEntry): Double {
        val base = when {
            entry.finished -> 1.5
            entry.positionMs != null && entry.durationSec > 0L -> {
                val share = (entry.positionMs / 1000.0 / entry.durationSec).coerceIn(0.0, 1.0)
                when {
                    share >= 0.75 -> 1.5
                    share >= 0.40 || entry.positionMs >= 180_000L -> 1.2
                    share >= 0.20 || entry.positionMs >= 60_000L -> 0.95
                    share < 0.10 && entry.positionMs < 30_000L && !entry.hearted -> -0.35
                    else -> 0.4
                }
            }
            entry.positionMs != null -> when {
                entry.positionMs >= 180_000L -> 1.2
                entry.positionMs >= 60_000L -> 0.95
                entry.positionMs < 30_000L && !entry.hearted -> -0.35
                else -> 0.4
            }
            // No stored watch position (e.g. imported Takeout history): treat as normal watch
            else -> 0.8
        }
        return base + if (entry.hearted) 0.8 else 0.0
    }

    /** Estimated completion ratio 0..1 when known, else null. */
    private fun completionRatio(entry: YtWatchEntry): Double? = when {
        entry.finished -> 1.0
        entry.positionMs != null && entry.durationSec > 0L ->
            (entry.positionMs / 1000.0 / entry.durationSec).coerceIn(0.0, 1.0)
        else -> null
    }

    /**
     * Extracts meaningful single tokens (including 2-3 char uppercase/alphanumeric domain acronyms
     * such as KI, AI, F1, LLM, GTA, CPU, BMW, PS5) and adjacent 2-word bigrams ("Unreal Engine").
     * Returns pairs of (foldedKey, displayText, specificityMultiplier).
     */
    internal fun extractTerms(text: String): List<Triple<String, String, Double>> {
        if (text.isBlank()) return emptyList()
        val rawTokens = WORD_SPLIT.split(text).filter { it.isNotBlank() }
        val kept = ArrayList<Pair<String, String>>(rawTokens.size)
        val out = ArrayList<Triple<String, String, Double>>(rawTokens.size * 2)
        val seen = HashSet<String>()

        for (raw in rawTokens) {
            val folded = YtFeedTopics.fold(raw)
            val valid = isValidToken(raw, folded)
            if (valid) {
                kept += folded to raw.trim()
                if (seen.add(folded)) {
                    out += Triple(folded, raw.trim(), 1.0)
                }
            } else {
                // Break bigram adjacency across stopwords/noise so unrelated words don't fuse
                kept += "" to ""
            }
        }

        for (i in 0 until kept.size - 1) {
            val (f1, d1) = kept[i]
            val (f2, d2) = kept[i + 1]
            if (f1.isEmpty() || f2.isEmpty() || f1 == f2) continue
            val bigramKey = "$f1 $f2"
            if (seen.add(bigramKey)) {
                out += Triple(bigramKey, "$d1 $d2", 1.45)
            }
        }
        return out
    }

    private fun isValidToken(raw: String, folded: String): Boolean {
        if (folded.isEmpty() || folded.all { it.isDigit() }) return false
        if (folded.length >= 4) return folded !in STOPWORDS
        if (folded.length in 2..3) {
            if (folded in SHORT_STOPWORDS) return false
            val hasLetter = raw.any { it.isLetter() }
            if (!hasLetter) return false
            // Keep uppercase acronyms ("KI", "AI", "LLM", "GTA", "BMW") & alphanumeric codes ("F1", "PS5", "M4")
            val isAcronym = raw.all { it.isUpperCase() || it.isDigit() }
            val isAlphaNum = raw.any { it.isDigit() } && raw.any { it.isLetter() }
            return isAcronym || isAlphaNum
        }
        return false
    }

    /** Builds a local consumption profile from [history] (oldest first, as WatchHistoryDao.getAll returns). */
    fun buildProfile(
        history: List<YtWatchEntry>,
        config: YtRankingConfig = YtRankingConfig.DEFAULT,
    ): YtConsumptionProfile {
        if (history.isEmpty()) return YtConsumptionProfile()
        val channelScores = HashMap<String, Double>()
        val nameScores = HashMap<String, Double>()
        val channelBounces = HashMap<String, Double>()
        val nameBounces = HashMap<String, Double>()
        val compSum = HashMap<String, Double>()
        val compCount = HashMap<String, Int>()
        val wordWeights = HashMap<String, Double>()
        val wordVideoCount = HashMap<String, Int>()
        val wordDisplay = HashMap<String, String>()
        val logDurations = ArrayList<Pair<Double, Double>>()
        var meaningfulCount = 0

        val total = history.size
        history.forEachIndexed { index, entry ->
            val depth = watchWeight(entry)
            // index = total - 1 is newest (age = 0)
            val age = (total - 1 - index).coerceAtLeast(0)
            val recency = 0.35 + 0.65 * exp(-age / config.recencyHalfSteps)
            val weight = depth * recency
            val key = entry.channelKey?.takeIf { it.isNotBlank() }
            val foldedName = foldName(entry.channelName)

            if (weight > 0.0) {
                if (depth >= 0.5) meaningfulCount++
                if (key != null) channelScores[key] = (channelScores[key] ?: 0.0) + weight
                if (foldedName != null) nameScores[foldedName] = (nameScores[foldedName] ?: 0.0) + weight
            } else if (weight < 0.0) {
                val neg = abs(weight)
                if (key != null) {
                    channelBounces[key] = (channelBounces[key] ?: 0.0) + neg
                    channelScores[key] = ((channelScores[key] ?: 0.0) - 0.5 * neg).coerceAtLeast(0.0)
                }
                if (foldedName != null) {
                    nameBounces[foldedName] = (nameBounces[foldedName] ?: 0.0) + neg
                    nameScores[foldedName] = ((nameScores[foldedName] ?: 0.0) - 0.5 * neg).coerceAtLeast(0.0)
                }
            }

            val comp = completionRatio(entry)
            if (comp != null && !entry.isShort) {
                if (key != null) {
                    compSum[key] = (compSum[key] ?: 0.0) + comp
                    compCount[key] = (compCount[key] ?: 0) + 1
                }
            }

            // Learn preferred video length from genuinely watched non-shorts
            if (!entry.isShort && depth >= 0.85 && entry.durationSec in 45L..21_600L) {
                logDurations += ln(entry.durationSec.toDouble()) to weight
            }

            if (depth >= config.minWatchWeightForTopic && entry.title.isNotBlank()) {
                for ((termKey, display, specMult) in extractTerms(entry.title)) {
                    wordWeights[termKey] = (wordWeights[termKey] ?: 0.0) + weight * specMult
                    wordVideoCount[termKey] = (wordVideoCount[termKey] ?: 0) + 1
                    wordDisplay.putIfAbsent(termKey, display)
                }
            }
        }

        // Adjust channel affinity by completion quality (loyal finishers up, chronic abandoners down)
        val completionMap = HashMap<String, Double>()
        for ((ch, cnt) in compCount) {
            val avg = (compSum[ch] ?: 0.0) / cnt
            completionMap[ch] = avg
            if (cnt >= 2 && ch in channelScores) {
                val mult = when {
                    avg >= 0.75 -> 1.18
                    avg <= 0.30 -> 0.65
                    else -> 0.85 + 0.35 * ((avg - 0.30) / 0.45)
                }
                channelScores[ch] = (channelScores[ch] ?: 0.0) * mult
            }
        }

        // Convert repeated fast bounces into explicit negative channel penalties
        val penalties = computePenalties(channelBounces, channelScores, config)
        val namePenalties = computePenalties(nameBounces, nameScores, config)

        // Filter and cap recurring organic keywords/bigrams
        val keywords = wordWeights.entries
            .filter { (word, _) -> (wordVideoCount[word] ?: 0) >= config.minKeywordVideos }
            .sortedByDescending { it.value }
            .take(config.maxKeywords)
            .associate { (word, score) -> (wordDisplay[word] ?: word) to score }

        // Weighted mean & spread of preferred log-duration (needs >= 3 non-short watches)
        var prefLogDur: Double? = null
        var prefSpread = 0.85
        if (logDurations.size >= 3) {
            val wSum = logDurations.sumOf { it.second }.coerceAtLeast(1e-6)
            val mean = logDurations.sumOf { it.first * it.second } / wSum
            val variance = logDurations.sumOf { (it.first - mean) * (it.first - mean) * it.second } / wSum
            prefLogDur = mean
            prefSpread = sqrt(variance).coerceIn(0.45, 1.50)
        }

        return YtConsumptionProfile(
            channelAffinity = channelScores.filterValues { it > 0.01 },
            channelNameAffinity = nameScores.filterValues { it > 0.01 },
            channelPenalty = penalties,
            channelNamePenalty = namePenalties,
            channelCompletion = completionMap,
            keywordAffinity = keywords,
            preferredLogDuration = prefLogDur,
            preferredLogSpread = prefSpread,
            watchedVideos = meaningfulCount,
        )
    }

    private fun computePenalties(
        bounces: Map<String, Double>,
        positives: Map<String, Double>,
        config: YtRankingConfig,
    ): Map<String, Double> {
        val out = HashMap<String, Double>()
        for ((key, bounce) in bounces) {
            val pos = positives[key] ?: 0.0
            // Require >= ~2 fast bounces and bounces outweighing positive watch history
            if (bounce >= 0.55 && bounce > pos * 0.6) {
                val net = bounce - pos * 0.35
                out[key] = (0.35 * ln(1.0 + net * 2.2)).coerceAtMost(config.maxChannelPenalty)
            }
        }
        return out
    }

    /** Builds batch-level medians and document frequencies once per ranking pass (O(N)). */
    fun buildFeedContext(items: List<YtFeedItem>, nowMs: Long): YtFeedContext {
        if (items.isEmpty()) return YtFeedContext(nowMs = nowMs)
        val byChannel = HashMap<String, ArrayList<Long>>()
        val bySource = HashMap<YtFeedSource, ArrayList<Long>>()
        val docFreq = HashMap<String, Int>()

        for (item in items) {
            if (item.views > 0L) {
                item.channelKey?.let { ch ->
                    byChannel.getOrPut(ch) { ArrayList() }.add(item.views)
                }
                bySource.getOrPut(item.source) { ArrayList() }.add(item.views)
            }
            if (item.title.isNotBlank()) {
                val seenInDoc = HashSet<String>()
                for ((termKey, _, _) in extractTerms(item.title)) {
                    if (seenInDoc.add(termKey)) {
                        docFreq[termKey] = (docFreq[termKey] ?: 0) + 1
                    }
                }
            }
        }

        val chMedians = HashMap<String, Long>(byChannel.size)
        for ((ch, list) in byChannel) {
            if (list.size >= 2) chMedians[ch] = median(list)
        }
        val srcMedians = HashMap<YtFeedSource, Long>(bySource.size)
        for ((src, list) in bySource) {
            if (list.size >= 3) srcMedians[src] = median(list)
        }
        return YtFeedContext(
            nowMs = nowMs,
            channelMedianViews = chMedians,
            sourceMedianViews = srcMedians,
            termDocFreq = docFreq,
            corpusSize = items.size,
        )
    }

    private fun median(values: List<Long>): Long {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2L
    }

    /** Affinity for [item]'s channel, falling back from channelId to normalized channelName. */
    fun channelAffinityOf(item: YtFeedItem, profile: YtConsumptionProfile): Double {
        val byKey = item.channelKey?.let { profile.channelAffinity[it] } ?: 0.0
        val byName = foldName(item.channelName)?.let { profile.channelNameAffinity[it] } ?: 0.0
        return maxOf(byKey, byName)
    }

    /** Negative bounce penalty for [item]'s channel (0 if none, positive number to subtract). */
    fun channelPenaltyOf(item: YtFeedItem, profile: YtConsumptionProfile): Double {
        val byKey = item.channelKey?.let { profile.channelPenalty[it] } ?: 0.0
        val byName = foldName(item.channelName)?.let { profile.channelNamePenalty[it] } ?: 0.0
        return maxOf(byKey, byName)
    }

    /** Additive score boost for a frequently watched channel (0 if below [YtRankingConfig.minAffinity]). */
    fun channelScore(
        item: YtFeedItem,
        profile: YtConsumptionProfile,
        config: YtRankingConfig = YtRankingConfig.DEFAULT,
    ): Double {
        val affinity = channelAffinityOf(item, profile)
        if (affinity < config.minAffinity) return 0.0
        return (0.48 * ln(1.0 + affinity)).coerceAtMost(config.maxChannelBoost)
    }

    /**
     * Best organically consumed keyword/bigram matching [item.title] (and [item.description] at
     * reduced weight), weighted by corpus IDF distinctiveness and accumulating top 2 hits with
     * diminishing returns. Returns null if nothing matches.
     */
    fun topicMatch(
        item: YtFeedItem,
        profile: YtConsumptionProfile,
        context: YtFeedContext? = null,
        config: YtRankingConfig = YtRankingConfig.DEFAULT,
    ): Pair<String, Double>? {
        if (profile.keywordAffinity.isEmpty()) return null
        if (item.title.isBlank() && item.description.isBlank()) return null

        val hits = ArrayList<Pair<String, Double>>(4)
        for ((word, rawWeight) in profile.keywordAffinity) {
            val inTitle = item.title.isNotBlank() && matchesTerm(item.title, word)
            val inDesc = !inTitle && item.description.isNotBlank() && matchesTerm(item.description, word)
            if (!inTitle && !inDesc) continue

            val folded = YtFeedTopics.fold(word)
            val idf = if (context != null && context.corpusSize >= 6) {
                val df = context.termDocFreq[folded] ?: 0
                (ln(1.0 + context.corpusSize.toDouble() / (1.0 + df)) / 1.4).coerceIn(0.45, 1.55)
            } else {
                1.0
            }
            val locationMult = if (inTitle) 1.0 else 0.42
            val effective = rawWeight * idf * locationMult
            hits += word to effective
        }
        if (hits.isEmpty()) return null

        hits.sortByDescending { it.second }
        val first = hits[0]
        val firstFolded = YtFeedTopics.fold(first.first)
        // Pick a second non-overlapping term so "Unreal Engine" + "Unreal" aren't double-counted
        val second = hits.drop(1).firstOrNull { (w, _) ->
            val fw = YtFeedTopics.fold(w)
            fw !in firstFolded && firstFolded !in fw
        }
        val combinedWeight = first.second + if (second != null) 0.45 * second.second else 0.0
        val boost = (0.24 * ln(1.0 + combinedWeight)).coerceAtMost(config.maxKeywordBoost)
        return first.first to boost
    }

    private fun matchesTerm(text: String, term: String): Boolean {
        val foldedTerm = YtFeedTopics.fold(term)
        // Short acronyms (2-3 chars like "AI", "KI", "F1") require exact whole-word boundary match
        // so "KI" does not match "Kinder" or "Kino"
        if (foldedTerm.length <= 3 && ' ' !in foldedTerm) {
            val tokens = WORD_SPLIT.split(YtFeedTopics.fold(text))
            return tokens.any { it == foldedTerm }
        }
        return YtFeedTopics.matches(text, term)
    }

    /**
     * External community quality score derived from views, upload age, channel-relative outlier
     * performance ("breakout hit"), and an adaptive ALL-CAPS clickbait guard for unfamiliar channels.
     */
    fun communityScore(
        item: YtFeedItem,
        context: YtFeedContext,
        profile: YtConsumptionProfile,
    ): YtCommunityScore {
        var boost = 0.0
        var communityHit = false

        val ageHours = if (item.uploadedMs > 0L && context.nowMs > item.uploadedMs) {
            ((context.nowMs - item.uploadedMs) / HOUR_MS).coerceAtLeast(1.0)
        } else {
            null
        }

        // 1. View velocity (views/hour): strongly prefers active hits over stale view totals
        if (item.views > 0L && ageHours != null) {
            val vph = item.views / ageHours
            boost += (0.055 * ln(1.0 + vph / 30.0)).coerceIn(0.0, 0.36)
        }

        // 2. Channel-relative outlier ("breakout hit"): video outperforming its own creator's norm
        if (item.views >= 2_000L) {
            val baseline = item.channelKey?.let { context.channelMedianViews[it] }
                ?: if (item.source == YtFeedSource.RELATED || item.source == YtFeedSource.TOPICS) {
                    context.sourceMedianViews[item.source]?.let { (it * 1.4).toLong() }
                } else {
                    null
                }
            if (baseline != null && baseline > 0L) {
                val ratio = item.views.toDouble() / baseline.toDouble()
                if (ratio >= 2.2) {
                    val outlier = (0.18 * ln(ratio)).coerceIn(0.0, 0.36)
                    boost += outlier
                    if (outlier >= 0.16) communityHit = true
                }
            }
        }

        // 3. Adaptive clickbait guard: only dampens ALL-CAPS/excessive punctuation on unfamiliar channels
        if (channelAffinityOf(item, profile) < YtRankingConfig.DEFAULT.minAffinity && isClickbaitTitle(item.title)) {
            boost -= 0.22
        }

        return YtCommunityScore(boost = boost, isCommunityHit = communityHit)
    }

    internal fun isClickbaitTitle(title: String): Boolean {
        if (title.length < 10) return false
        if (title.contains("!!!") || title.contains("???") || title.contains("?!?")) return true
        var letters = 0
        var uppers = 0
        for (c in title) {
            if (c.isLetter()) {
                letters++
                if (c.isUpperCase()) uppers++
            }
        }
        return letters >= 12 && (uppers.toDouble() / letters) >= 0.70
    }

    /**
     * Smooth freshness & aging score replacing the hard 48-hour cliff:
     * fresh uploads rise smoothly; >90-day videos gently decay unless strongly matched by history.
     */
    fun freshnessScore(
        item: YtFeedItem,
        nowMs: Long,
        hasStrongPersonalMatch: Boolean,
    ): Double {
        if (item.uploadedMs <= 0L || nowMs < item.uploadedMs) return 0.0
        val ageHours = (nowMs - item.uploadedMs) / HOUR_MS
        if (ageHours <= 7.0 * DAY_HOURS) {
            return 0.36 * exp(-ageHours / 48.0)
        }
        if (ageHours > 90.0 * DAY_HOURS && !hasStrongPersonalMatch) {
            return -0.14
        }
        return 0.0
    }

    /** Gentle bonus for videos matching the user's learned preferred duration; gentle penalty for extremes. */
    fun lengthFitScore(item: YtFeedItem, profile: YtConsumptionProfile): Double {
        val pref = profile.preferredLogDuration ?: return 0.0
        if (item.durationSec <= 0L || item.isLive || item.isShort) return 0.0
        val z = abs(ln(item.durationSec.toDouble()) - pref) / profile.preferredLogSpread
        return when {
            z <= 0.75 -> 0.16 * (1.0 - z / 0.75)
            z >= 2.0 -> -(0.08 * (z - 2.0)).coerceAtMost(0.20)
            else -> 0.0
        }
    }

    /** Impression fatigue penalty when a video was shown repeatedly on top and never started. */
    fun fatiguePenalty(appearances: Int, progress: Float): Double {
        if (appearances < 2 || progress >= YtFeedEngine.STARTED) return 0.0
        return (0.25 * (appearances - 1)).coerceAtMost(0.65)
    }

    /** True when [rules] still has the untouched default Browse source mix. */
    fun isDefaultBrowseMix(rules: YtFeedRules): Boolean {
        if (rules.onlyMusic || rules.onlyLearning) return false
        return rules.weight(YtFeedSource.SUBSCRIPTIONS) == 4 &&
            rules.weight(YtFeedSource.RELATED) == 0 &&
            rules.weight(YtFeedSource.MUSIC) == 1 &&
            rules.weight(YtFeedSource.PODCASTS) == 1 &&
            rules.weight(YtFeedSource.TRAILERS) == 1 &&
            rules.weight(YtFeedSource.GAMING) == 1
    }

    /**
     * Adjusts untouched default Browse weights when real watch history exists so subscriptions,
     * related/YT-home recommendations and organic topics dominate instead of generic charts.
     * When [items] is supplied, chart categories with zero history overlap are dynamically muted
     * to 0 unless explicitly selected as [chosenChart].
     * Never overrides custom user weights or other intents (Subscriptions, Music, Learn).
     */
    fun effectiveWeights(
        rules: YtFeedRules,
        profile: YtConsumptionProfile,
        items: List<YtFeedItem>? = null,
        chosenChart: YtFeedSource? = null,
    ): YtFeedRules {
        if (!profile.hasHistory) return rules
        if (!isDefaultBrowseMix(rules)) return rules
        var out = rules
            .withWeight(YtFeedSource.SUBSCRIPTIONS, 7)
            .withWeight(YtFeedSource.RELATED, 4)

        if (items != null) {
            for (chart in CHART_SOURCES) {
                if (chart == chosenChart) continue
                val hasOverlap = items.any { item ->
                    item.source == chart && (
                        channelAffinityOf(item, profile) >= YtRankingConfig.DEFAULT.minAffinity ||
                            topicMatch(item, profile) != null
                        )
                }
                if (!hasOverlap) {
                    out = out.withWeight(chart, 0)
                }
            }
        }
        return out
    }

    /** Source trust prior used by score-first unified ranking in default Browse mode. */
    fun sourcePrior(source: YtFeedSource): Double = when (source) {
        YtFeedSource.SUBSCRIPTIONS -> 0.28
        YtFeedSource.CONTINUE -> 0.20
        YtFeedSource.RELATED -> 0.16
        YtFeedSource.TOPICS -> 0.12
        YtFeedSource.LIVE -> 0.08
        else -> 0.0
    }

    /**
     * Score-first unified ranking with an 80/20 exploration interleave for default Browse:
     * - Ranks all candidates by their calibrated unified score (instead of letting low-scoring
     *   generic chart items leapfrog strong personal matches via round-robin quotas).
     * - Prevents filter bubbles by placing a high-scoring discovery video from an unfamiliar
     *   creator (topic match, community hit, or strong recommendation) every ~4-5 slots.
     */
    fun rankWithExploration(
        scored: List<YtRanked>,
        profile: YtConsumptionProfile,
    ): List<YtRanked> {
        if (scored.size <= 3) return scored.sortedByDescending { it.score }

        val ranked = scored.map { r ->
            r.copy(score = r.score + sourcePrior(r.item.source))
        }.sortedWith(compareByDescending<YtRanked> { it.score }.thenBy { it.item.rank })

        val core = ArrayList<YtRanked>(ranked.size)
        val discovery = ArrayList<YtRanked>(ranked.size / 3)
        val rest = ArrayList<YtRanked>(ranked.size / 4)

        for (entry in ranked) {
            val isCore = channelAffinityOf(entry.item, profile) >= YtRankingConfig.DEFAULT.minAffinity ||
                entry.item.source == YtFeedSource.SUBSCRIPTIONS ||
                entry.item.source == YtFeedSource.CONTINUE ||
                entry.reasons.any { it.kind == YtReasonKind.BOOSTED || it.kind == YtReasonKind.HEARTED }
            if (isCore) {
                core += entry
                continue
            }
            val qualityDiscovery = (
                entry.item.source == YtFeedSource.TOPICS ||
                    entry.reasons.any {
                        it.kind == YtReasonKind.CONSUMED_TOPIC ||
                            it.kind == YtReasonKind.COMMUNITY_HIT ||
                            it.kind == YtReasonKind.RELATED
                    }
                ) && entry.score >= 0.85
            if (qualityDiscovery) {
                val hasTag = entry.reasons.any {
                    it.kind == YtReasonKind.CONSUMED_TOPIC || it.kind == YtReasonKind.COMMUNITY_HIT
                }
                discovery += if (hasTag) {
                    entry
                } else {
                    entry.copy(reasons = entry.reasons + YtReason(YtReasonKind.DISCOVERY))
                }
            } else {
                rest += entry
            }
        }

        if (discovery.isEmpty()) return core + rest
        if (core.isEmpty()) return discovery + rest

        // 80/20 interleave: 3-4 core videos, then 1 top discovery video; unmatched generic charts last
        val out = ArrayList<YtRanked>(ranked.size)
        var ci = 0
        var di = 0
        while (ci < core.size || di < discovery.size) {
            val block = if (out.isEmpty()) 3 else 4
            repeat(block) {
                if (ci < core.size) out += core[ci++]
            }
            if (di < discovery.size) {
                out += discovery[di++]
            }
            if (ci >= core.size && di < discovery.size) {
                while (di < discovery.size) out += discovery[di++]
            }
        }
        out += rest
        return out
    }

    /**
     * Picks up to [count] diverse watch-history seeds for RELATED lookups from genuinely watched
     * videos weighted by watch depth, recency and channel affinity, rotating on pull-to-refresh.
     */
    fun pickRelatedSeeds(
        history: List<YtWatchEntry>,
        profile: YtConsumptionProfile,
        round: Int,
        count: Int = 4,
        poolSize: Int = 20,
    ): List<YtWatchEntry> {
        val eligible = history.filter { !it.isShort && it.videoId.isNotBlank() }
        if (eligible.isEmpty()) return emptyList()
        val total = eligible.size
        val scored = eligible.mapIndexedNotNull { index, entry ->
            val depth = watchWeight(entry)
            if (depth < 0.5) return@mapIndexedNotNull null
            val age = (total - 1 - index).coerceAtLeast(0)
            val recency = 0.4 + 0.6 * exp(-age / YtRankingConfig.DEFAULT.recencyHalfSteps)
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

    /**
     * Picks up to [count] top organic topic queries (preferring specific 2-word phrases and
     * strong recurring topics) for background discovery searches, rotated on pull-to-refresh.
     */
    fun pickAutoTopicQueries(
        profile: YtConsumptionProfile,
        round: Int,
        count: Int = 2,
        poolSize: Int = 8,
    ): List<String> {
        if (profile.keywordAffinity.isEmpty()) return emptyList()
        val chosen = ArrayList<String>(poolSize)
        val chosenFolded = ArrayList<String>(poolSize)
        val ordered = profile.keywordAffinity.entries
            .filter { it.value >= 2.2 }
            .sortedByDescending { (term, w) -> if (' ' in term) w * 1.25 else w }

        for ((term, _) in ordered) {
            val f = YtFeedTopics.fold(term)
            if (chosenFolded.any { it == f || f in it || it in f }) continue
            chosen += term
            chosenFolded += f
            if (chosen.size >= poolSize) break
        }
        return YtRotation.window(chosen, round, count)
    }

    private fun foldName(name: String?): String? =
        name?.trim()?.takeIf { it.isNotEmpty() }?.let { YtFeedTopics.fold(it) }
}
