package com.furina.classtools.features.home

import android.content.res.AssetManager
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.Serializable

internal const val HOME_WEATHER_REFRESH_MS = 15L * 60 * 1000
internal const val HOME_WEATHER_FRESH_MS = 45L * 60 * 1000

internal data class HomeRegion(val id: String, val name: String, val parent: String = "") {
    val label: String get() = if (id == minhou.id) "福州市闽侯县" else listOf(parent, name).filter(String::isNotBlank).joinToString(" · ")

    companion object {
        val minhou = HomeRegion("minhou", "闽侯县", "福建省 · 福州市")
    }
}

internal fun loadHomeRegions(assets: AssetManager): List<HomeRegion> {
    val others = runCatching {
        assets.open("home_regions.tsv").bufferedReader().useLines { rows ->
            rows.filterNot { it.startsWith("#") }.mapNotNull { row ->
                val fields = row.split('\t')
                if (fields.size != 5 || fields[0] == HomeRegion.minhou.id) null
                else HomeRegion(fields[0], fields[1], fields[2])
            }.toList()
        }
    }.getOrDefault(emptyList())
    return listOf(HomeRegion.minhou) + others
}

@Serializable
internal data class HomeWeather(
    val regionId: String,
    val validTime: String,
    val conditionCode: Int,
    val conditionText: String,
    val temperatureC: Double? = null,
    val sunrise: String? = null,
    val sunset: String? = null,
    val cooling: Boolean = false,
    val attributions: List<String> = emptyList(),
) {
    private val severe: Boolean get() = conditionCode in severeCodes
    val important: Boolean get() = severe

    fun validFor(id: String, nowMillis: Long): Boolean {
        val time = instantOrNull(validTime)?.toEpochMilli() ?: return false
        return regionId == id && time > 0 && nowMillis >= time && nowMillis - time < HOME_WEATHER_FRESH_MS &&
            conditionCode in 100..999 && conditionCode != 999 && conditionText.isNotBlank() &&
            (temperatureC == null || temperatureC.isFinite() && temperatureC in -90.0..65.0)
    }

    fun topicAt(nowMillis: Long): HomeTopic? {
        if (severe) return null
        return when {
            conditionCode in rainCodes -> HomeTopic.RAIN
            conditionCode == 900 || (temperatureC ?: 0.0) >= 35.0 -> HomeTopic.HEAT
            cooling -> HomeTopic.COOLING
            conditionCode == 100 -> daylightTopic(nowMillis)
            conditionCode in 101..104 -> HomeTopic.CLOUD
            else -> null
        }
    }

    internal fun daylightTopic(nowMillis: Long): HomeTopic? {
        val now = Instant.ofEpochMilli(nowMillis)
        val rise = instantOrNull(sunrise) ?: return null
        val set = instantOrNull(sunset) ?: return null
        val regionZone = ZoneId.of("Asia/Shanghai")
        val date = now.atZone(regionZone).toLocalDate()
        if (set <= rise || rise.atZone(regionZone).toLocalDate() != date ||
            set.atZone(regionZone).toLocalDate() != date) return null
        return if (now >= rise && now < set) HomeTopic.CLEAR_DAY else HomeTopic.CLEAR_NIGHT
    }

    internal fun solarAt(now: Long): HomeSolar? {
        if (important || daylightTopic(now) == null) return null
        val near = HOME_CONTENT_PERIOD_MS
        return when {
            instantOrNull(sunrise)?.let { kotlin.math.abs(now - it.toEpochMilli()) < near } == true -> HomeSolar.SUNRISE
            instantOrNull(sunset)?.let { kotlin.math.abs(now - it.toEpochMilli()) < near } == true -> HomeSolar.SUNSET
            else -> null
        }
    }

    companion object {
        private val rainCodes = setOf(300, 305, 306, 309, 314, 399)
        private val severeCodes = setOf(301, 302, 303, 304, 307, 308, 310, 311, 312, 313, 315, 316, 317, 318, 402, 403, 410, 507, 508, 514, 515)
    }
}

internal enum class HomeAtmosphere { RAIN, SUN, NIGHT, PARTLY_CLOUDY, CLOUD, OVERCAST, FOG, SNOW, STORM, HEAVY_RAIN }

internal fun homeAtmosphere(weather: HomeWeather?, now: Long, time: HomeTopic): HomeAtmosphere? {
    val code = weather?.conditionCode ?: 0
    val night = when (weather?.daylightTopic(now)) {
        HomeTopic.CLEAR_DAY -> false
        HomeTopic.CLEAR_NIGHT -> true
        else -> time == HomeTopic.DUSK || time == HomeTopic.NIGHT
    }
    return when {
        code in 302..304 -> HomeAtmosphere.STORM
        (weather?.important == true && code in 300..318) || code == 351 -> HomeAtmosphere.HEAVY_RAIN
        code in 300..318 || code == 350 || code == 399 -> HomeAtmosphere.RAIN
        code in 400..410 || code in 456..457 || code == 499 -> HomeAtmosphere.SNOW
        code in 500..501 || code in 509..510 || code in 514..515 -> HomeAtmosphere.FOG
        weather?.important == true -> null
        code == 104 || code == 154 -> HomeAtmosphere.OVERCAST
        code in 151..153 || (code in 101..103 && night) -> HomeAtmosphere.CLOUD
        code in 101..103 -> HomeAtmosphere.PARTLY_CLOUDY
        code == 100 && !night -> HomeAtmosphere.SUN
        code == 150 || night -> HomeAtmosphere.NIGHT
        else -> null
    }
}

@Serializable
internal data class HomePhraseRotation(val revision: String, val entries: List<HomePhrase>)

@Serializable
internal data class HomePhraseBatch(
    val generatedAt: String,
    val expiresAt: String,
    val entries: List<HomePhrase>,
    val englishTypography: String = "large",
    val rotation: HomePhraseRotation? = null,
    val card: HomeCardChannel? = null,
) {
    fun validAt(now: Long): Boolean {
        val from = instantOrNull(generatedAt)?.toEpochMilli() ?: return false
        val to = instantOrNull(expiresAt)?.toEpochMilli() ?: return false
        return from <= now && now < to && to - from in 1..(72L * 60 * 60 * 1000)
    }
}

internal fun instantOrNull(value: String?): Instant? =
    value?.let { runCatching { Instant.parse(it) }.getOrNull() }
