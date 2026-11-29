package com.furina.classtools.ui.screens.home

import com.furina.classtools.data.network.ApiResponse
import com.furina.classtools.data.network.HttpTransport
import com.furina.classtools.data.timetable.Course
import com.furina.classtools.data.timetable.TtCalendar
import com.furina.classtools.data.timetable.TtSnapshot
import com.furina.classtools.data.timetable.TtSource
import com.furina.classtools.features.home.HomeAtmosphere
import com.furina.classtools.features.home.HomeContextRepository
import com.furina.classtools.features.home.HomeTopic
import com.furina.classtools.features.home.HomeWeather
import com.furina.classtools.features.home.homeAtmosphere
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HomeContextLogicTest {
    @get:Rule val files = TemporaryFolder()
    private val zone = ZoneId.of("Asia/Shanghai")
    private val date = LocalDate.of(2026, 11, 23)
    private fun at(hour: Int, minute: Int = 0): Long = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    private fun iso(time: Long) = Instant.ofEpochMilli(time).toString()

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun atmosphereFeedbackIgnoresRepeatedClicksAndExpiresWithoutMotion() = runTest {
        val response = HomeAtmosphereResponse(active = true)
        response.trigger()
        launch { response.play(motion = false) }
        runCurrent()
        assertTrue(response.showFeedback)
        advanceTimeBy(1500)
        repeat(10) { response.trigger() }
        assertEquals(1, response.tap)
        assertEquals(0f, response.progress.value, 0f)
        advanceTimeBy(700)
        runCurrent()
        assertFalse(response.showFeedback)
        response.trigger()
        assertEquals(2, response.tap)
        assertTrue(response.showFeedback)
        val inactive = HomeAtmosphereResponse(active = false)
        inactive.trigger()
        assertFalse(inactive.showFeedback)
    }

    @Test fun nightWeatherAndFreshRainRespectTheRegionAndTimestamp() {
        val record = HomeWeather("minhou", iso(at(21, 3)), 100, "晴", 17.0, iso(at(6, 30)), iso(at(17, 20)))
        assertTrue(record.validFor("minhou", at(21, 4)))
        assertFalse(record.validFor("different", at(21, 4)))
        assertFalse(record.validFor("minhou", at(21)))
        assertFalse(record.validFor("minhou", at(21, 48)))
        assertEquals(HomeTopic.CLEAR_NIGHT, record.topicAt(at(21, 4)))
        assertEquals(HomeTopic.RAIN, record.copy(conditionCode = 305).topicAt(at(21, 4)))
        assertNull(record.copy(sunrise = null).topicAt(at(21, 4)))
        assertTrue(record.copy(conditionCode = 310).important)
        assertNull(record.copy(conditionCode = 310).topicAt(at(21, 4)))
    }

    @Test fun decorationUsesObservedRainAndSunAndFallsBackToTimeAtNight() {
        val sunrise = iso(at(6, 30))
        val sunset = iso(at(17, 20))
        val sunny = HomeWeather("minhou", iso(at(17)), 100, "晴", 16.0, sunrise, sunset)
        assertEquals(HomeAtmosphere.SUN, homeAtmosphere(sunny, at(17), HomeTopic.DAY))
        assertEquals(HomeAtmosphere.NIGHT, homeAtmosphere(sunny, at(17, 21), HomeTopic.DAY))
        assertEquals(HomeAtmosphere.NIGHT, homeAtmosphere(sunny.copy(conditionCode = 150), at(17, 21), HomeTopic.DAY))
        assertEquals(HomeAtmosphere.RAIN, homeAtmosphere(sunny.copy(conditionCode = 350), at(21), HomeTopic.DUSK))
        assertEquals(HomeAtmosphere.OVERCAST, homeAtmosphere(sunny.copy(conditionCode = 104), at(17), HomeTopic.DAY))
        assertEquals(HomeAtmosphere.PARTLY_CLOUDY, homeAtmosphere(sunny.copy(conditionCode = 103), at(17), HomeTopic.DAY))
        assertEquals(HomeAtmosphere.CLOUD, homeAtmosphere(sunny.copy(conditionCode = 153), at(17, 21), HomeTopic.DAY))
        assertEquals(HomeAtmosphere.STORM, homeAtmosphere(sunny.copy(conditionCode = 302), at(21), HomeTopic.NIGHT))
        assertEquals(HomeAtmosphere.HEAVY_RAIN, homeAtmosphere(sunny.copy(conditionCode = 307), at(21), HomeTopic.NIGHT))
        assertEquals(HomeAtmosphere.SNOW, homeAtmosphere(sunny.copy(conditionCode = 457), at(21), HomeTopic.NIGHT))
        assertEquals(HomeAtmosphere.FOG, homeAtmosphere(sunny.copy(conditionCode = 501), at(17), HomeTopic.DAY))
        assertNull(homeAtmosphere(sunny.copy(conditionCode = 507), at(21), HomeTopic.NIGHT))
        assertNull(homeAtmosphere(null, at(17), HomeTopic.DAY))
        assertEquals(HomeAtmosphere.NIGHT, homeAtmosphere(null, at(21), HomeTopic.DUSK))
    }

    @Test fun courseFactsUseBellsAndSeparateUnknownFromNoClass() {
        val snapshot = TtSnapshot(listOf(Course("测试课程", "", "测试楼", 0, 1, 2)), date.toString())
        fun resolve(time: Long, value: TtSnapshot = snapshot): HomeCourseContext {
            val day = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
            return homeCourseContext(TtCalendar.plan(value, time, zone), null, time, day, zone)
        }

        assertEquals(HomeTopic.UPCOMING, resolve(at(8, 4)).topic)
        assertEquals(HomeTopic.ONGOING, resolve(at(8, 10)).topic)
        assertEquals(HomeTopic.BREAK, resolve(at(8, 51)).topic)
        assertEquals(HomeTopic.ENDED, resolve(at(9, 40)).topic)
        assertEquals(HomeTopic.NO_CLASS, resolve(at(21) + 8 * 60 * 60_000L).topic)
        val weekTwo = TtSnapshot(listOf(Course("仅第二周", "", "", 0, 1, 1, weeks = "2")), date.toString())
        assertEquals(HomeTopic.NO_CLASS, resolve(at(8, 4), weekTwo).topic)

        val now = at(8, 4)
        assertEquals("正在读取课表", homeCourseContext(null, HomeLoadState(loading = true), now, date, zone).status)
        assertEquals("尚未配置课表", homeCourseContext(null, HomeLoadState(), now, date, zone).status)
        assertEquals("课表读取失败", homeCourseContext(null, HomeLoadState(error = "超时"), now, date, zone).status)
        val stale = HomeLoadState(HomeTimetableSnapshot(snapshot, TtSource.CACHE, now - 7 * 60 * 60_000))
        assertNull(homeCourseContext(TtCalendar.plan(snapshot, now, zone), stale, now, date, zone).topic)
        val tomorrowOnly = TtSnapshot(listOf(Course("明日课程", "", "", 1, 1, 2)), date.toString())
        val nextDay = resolve(now, tomorrowOnly)
        assertEquals("查看明日课表", nextDay.action)
        assertEquals(date.plusDays(1).toString(), nextDay.focus?.date)
        assertEquals(true, nextDay.focus?.isDateOnly)
    }

    @Test fun transportIsThrottledAndRejectsPreviousRegionOrMalformedWeather() = runTest {
        val now = at(9)
        val requests = mutableListOf<String>()
        var response = """{"regionId":"minhou","validTime":"""" + iso(now) + """","conditionCode":305,"conditionText":"小雨"}"""
        val transport = HttpTransport { request ->
            assertTrue(request.headers.isEmpty())
            requests += request.url
            if (request.url.endsWith("/content/v1?view=channel")) ApiResponse(503)
            else ApiResponse(200, response)
        }
        val repo = HomeContextRepository("https://fixture.invalid", files.newFolder().resolve("phrases.json"), transport)
        assertEquals("minhou", repo.weather("minhou", now)?.regionId)
        assertEquals("minhou", repo.weather("minhou", now + 90_000)?.regionId)
        assertEquals(1, requests.size)
        assertNull(repo.weather("other", now + 90_000))
        assertEquals(2, requests.size)
        response = """{"regionId":"minhou","validTime":"not-a-time","conditionCode":100,"conditionText":"晴"}"""
        assertNull(repo.weather("minhou", now + 15 * 60_000))
        assertNull(repo.cachedWeather("minhou", now + 15 * 60_000))
        assertNull(repo.content(now))
        assertNull(repo.content(now + 59_000))
        assertEquals(1, requests.count { it.endsWith("/content/v1?view=channel") })
    }

    private fun slot(start: Long, end: Long, text: String, source: String = "server-batch-v2") = ApiResponse(200, """{
      "generatedAt":"${iso(start)}", "expiresAt":"${iso(end)}",
      "card":{"source":"$source","revision":"${"a".repeat(64)}","policyRevision":"${"b".repeat(64)}",
        "pollSeconds":60,"recentHours":24,
        "show":{"phrase":true,"date":true,"greeting":true,"weather":true,"atmosphere":true},
        "items":[{"id":"card-0123456789abcdef01234567","group":"FUN","text":"$text","size":"large","weight":1}]}
    }""")

    @Test fun nextHalfHourBypassesThrottleAndDropsExpiredTextWhenOffline() = runTest {
        var response = slot(at(9), at(9, 30), "上一批主句")
        val cache = files.newFolder().resolve("phrases.json")
        val repository = HomeContextRepository("https://fixture.invalid", cache, HttpTransport { response })
        assertEquals("上一批主句", repository.content(at(9, 29) + 30_000)?.card?.items?.single()?.text)
        response = slot(at(9, 30), at(10), "当前批次主句")
        assertEquals("当前批次主句", repository.content(at(9, 30))?.card?.items?.single()?.text)
        assertFalse(cache.readText().contains("上一批主句"))
        response = ApiResponse(503)
        assertNull(repository.content(at(10)))
        assertFalse(cache.exists())
    }

    @Test fun discards_old_channel_and_legacy_disk_content() = runTest {
        val legacy = slot(at(9), at(9, 30), "旧频道带有内置短句", source = "minhou-server-v1")
        val cache = files.newFolder().resolve("phrases.json").apply { writeText(legacy.body) }
        val repository = HomeContextRepository("https://fixture.invalid", cache, HttpTransport { legacy })
        assertNull(repository.cachedContent(at(9)))
        assertNull(repository.content(at(9)))
    }
}
