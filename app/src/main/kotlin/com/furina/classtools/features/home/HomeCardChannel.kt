package com.furina.classtools.features.home

import kotlin.random.Random
import kotlinx.serialization.Serializable

@Serializable
internal data class HomeCardSections(
    val phrase: Boolean,
    val date: Boolean,
    val greeting: Boolean,
    val weather: Boolean,
    val atmosphere: Boolean,
)

@Serializable
internal data class HomeCardChannel(
    val revision: String,
    val policyRevision: String,
    val pollSeconds: Int,
    val recentHours: Int,
    val show: HomeCardSections,
    val items: List<HomeCardItem>,
    val source: String = "",
) {
    fun valid(): Boolean =
        source == "server-batch-v2" && revision.matches(CHANNEL_REVISION) && policyRevision.matches(CHANNEL_REVISION) &&
            pollSeconds in 30..900 && recentHours in 1..168 && items.size <= 112 && items.all(HomeCardItem::valid)

    fun pick(english: Boolean, history: Map<String, Long>, now: Long, last: String?, seed: Int): HomeCardItem? {
        if (!show.phrase) return null
        val eligible = items.filter { english || it.group !in ENGLISH_GROUPS }
        val alternatives = eligible.filter { it.id != last }.ifEmpty { eligible }
        if (alternatives.isEmpty()) return null
        val cutoff = now - recentHours * 3_600_000L
        fun seen(item: HomeCardItem): Long = history[item.id]?.takeIf { it in cutoff..now } ?: 0L
        val unseen = alternatives.filter { seen(it) == 0L }
        val candidates = unseen.ifEmpty {
            val oldest = alternatives.minOf(::seen)
            alternatives.filter { seen(it) == oldest }
        }
        return candidates.distinctBy(HomeCardItem::id).random(Random(seed))
    }
}

private val ENGLISH_GROUPS = setOf("ENGLISH_SENTENCE", "ENGLISH_QUOTE")
private val CHANNEL_REVISION = Regex("[0-9a-f]{64}")
private val CHANNEL_ID = Regex("card-[0-9a-f]{24}")

@Serializable
internal data class HomeCardItem(
    val id: String,
    val group: String,
    val weight: Int,
    val text: String,
    val size: String,
    val caption: String? = null,
    val credit: String? = null,
    val url: String? = null,
) {
    fun valid(): Boolean = id.matches(CHANNEL_ID) && group.length in 1..32 && weight in 1..10 &&
        text.isNotBlank() &&
        listOfNotNull(text, caption, credit).all { it.length <= 180 && it.none(Char::isISOControl) }

    fun phrase() = HomePhrase(id, text, translation = caption, sourceTitle = credit, sourceUrl = url, cardSize = size)
}
