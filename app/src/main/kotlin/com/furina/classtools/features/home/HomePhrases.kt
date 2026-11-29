package com.furina.classtools.features.home

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.Serializable

internal enum class HomeTopic {
    MORNING, DAY, DUSK, NIGHT,
    CLEAR_DAY, CLEAR_NIGHT, CLOUD, RAIN, HEAT, COOLING,
    UPCOMING, BREAK, ONGOING, ENDED, NO_CLASS,
    ENGLISH, EVERYDAY, STUDY, GENERAL;


}

@Serializable
internal enum class HomeSolar { SUNRISE, SUNSET }

@Serializable
internal data class HomePhrase(
    val id: String,
    val text: String,
    val translation: String? = null,
    val sourceTitle: String? = null,
    val sourceUrl: String? = null,
    val cardSize: String? = null,
) {
    val credit: String? get() = sourceTitle
}

@Serializable
internal data class HomeContentPreferences(
    val funContent: Boolean = true,
    val onlineContent: Boolean = true,
    val english: Boolean = true,
    val motion: Boolean = true,
    val regionId: String? = null,
)

internal const val HOME_RECENT_MS = 7L * 24 * 60 * 60 * 1000
internal const val HOME_RECENT_LIMIT = 160
internal const val HOME_CONTENT_PERIOD_MS = 30L * 60 * 1000

internal data class HomeCardTime(val date: LocalDate, val time: HomeTopic) {
    companion object {
        fun at(now: Long, zone: ZoneId): HomeCardTime {
            val local = Instant.ofEpochMilli(now).atZone(zone)
            val time = when (local.hour) {
                in 5..8 -> HomeTopic.MORNING
                in 9..17 -> HomeTopic.DAY
                in 18..22 -> HomeTopic.DUSK
                else -> HomeTopic.NIGHT
            }
            return HomeCardTime(local.toLocalDate(), time)
        }
    }
}
