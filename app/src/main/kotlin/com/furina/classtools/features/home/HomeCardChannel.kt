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
    val contextSlack: Int,
    val toneWeight: Int,
    val show: HomeCardSections,
    val items: List<HomeCardItem>,
) {
    fun valid(): Boolean =
        revision.matches(CHANNEL_REVISION) && policyRevision.matches(CHANNEL_REVISION) &&
            pollSeconds in 30..900 && recentHours in 1..168 && contextSlack in 0..10 &&
            toneWeight in 0..5 && items.size <= 112 && items.all(HomeCardItem::valid)

    fun pick(facts: Set<String>, history: Map<String, Long>, now: Long, last: String?, seed: Int): HomeCardItem? {
        if (!show.phrase) return null
        val eligible = items.filter { it.allowed(facts) }
        val alternatives = eligible.filter { it.id != last }.ifEmpty { eligible }
        if (alternatives.isEmpty()) return null
        val cutoff = now - recentHours * 3_600_000L
        fun seen(item: HomeCardItem): Long = history[item.id]?.takeIf { it in cutoff..now } ?: 0L
        val unseen = alternatives.filter { seen(it) == 0L }
        val candidates = unseen.ifEmpty {
            val oldest = alternatives.minOf(::seen)
            alternatives.filter { seen(it) == oldest }
        }
        fun score(item: HomeCardItem) = item.score + if (item.tone in facts) toneWeight else 0
        val threshold = candidates.maxOf(::score) - contextSlack
        val matched = candidates.filter { score(it) >= threshold }
        val previousGroups = eligible.filter { it.id == last }.map { it.group }.toSet()
        val diverse = matched.filterNot { it.group in previousGroups }.ifEmpty { matched }
        val groups = diverse.groupBy { it.group }.values.map { it.distinctBy(HomeCardItem::id) }
        val random = Random(seed)
        var ticket = random.nextInt(groups.sumOf { it.first().weight })
        val group = groups.first {
            ticket -= it.first().weight
            ticket < 0
        }
        return group[random.nextInt(group.size)]
    }
}

private val CHANNEL_REVISION = Regex("[0-9a-f]{64}")
private val CHANNEL_ID = Regex("card-[0-9a-f]{24}")

@Serializable
internal data class HomeCardItem(
    val id: String,
    val group: String,
    val weight: Int,
    val text: String,
    val requires: List<String>,
    val avoids: List<String>,
    val score: Int,
    val tone: String,
    val size: String,
    val caption: String? = null,
    val credit: String? = null,
    val url: String? = null,
) {
    fun valid(): Boolean = id.matches(CHANNEL_ID) && group.length in 1..32 && weight in 1..10 &&
        score in 0..100 && requires.size <= 10 && avoids.size <= 32 && text.isNotBlank() &&
        listOfNotNull(text, caption, credit).all { it.length <= 180 && it.none(Char::isISOControl) }

    fun allowed(facts: Set<String>): Boolean = requires.all(facts::contains) && avoids.none(facts::contains)

    fun phrase() = HomePhrase(id, text, HomeTopic.GENERAL, HomeTone.GENTLE,
        translation = caption, sourceTitle = credit, sourceUrl = url, cardSize = size)
}

internal fun HomePhraseContext.cardFacts(preferences: HomeContentPreferences): Set<String> = buildSet {
    add("time:${time.name}")
    add("tone:${preferences.tone.name}")
    weather?.let { add("weather:${it.name}") }
    course?.let { add("course:${it.name}") }
    solar?.let { add("solar:${it.name}") }
    if (classDay) add("day:CLASS_DAY")
    if (importantWeather) add("alert:weather")
    if (urgentCourse) add("alert:course")
    if (preferences.english) add("pref:english")
}
