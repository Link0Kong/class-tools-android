package com.furina.classtools.data.jw

import com.furina.classtools.data.network.NetJson
import org.junit.Assert.assertEquals
import org.junit.Test

class JwDashboardTest {
    @Test fun queryReplyPreservesPartialRowsAndOptionalTotals() {
        val reply = NetJson.decodeFromString<JwReply>(
            """{"ok":true,"status":"done","reason":null,"result":{"version":1,"fetchedAt":"2026-12-10T08:00:00Z",
               "sections":[{"id":"grades","title":"成绩","state":"partial","note":"部分记录","summary":"已读1门",
               "items":[{"title":"合成课程","detail":"成绩 0"}],"bars":[{"label":"低于60","count":1}],"total":9},
               {"id":"exams","title":"考试","state":"empty","items":[],"total":null}]}}"""
        )
        val parts = requireNotNull(reply.result).sections
        assertEquals(9, parts[0].total)
        assertEquals("成绩 0", parts[0].items.single().detail)
        assertEquals(1, parts[0].bars.single().count)
        assertEquals(null, parts[1].total)
        assertEquals("empty", parts[1].state)
        assertEquals(1.0, parts[0].chartsFor("").single().points.single().value, 0.0)
        assertEquals("部分已读 · 1 条", parts[0].statusText())
    }

    @Test fun termChartsAndAgendaDecodeWithoutLosingDecimalOrZero() {
        val report = NetJson.decodeFromString<JwReport>("""{"version":1,"fetchedAt":"","agenda":[
          {"sectionId":"exams","title":"合成课","when":"2027-01-12","detail":"考试"}],"sections":[
          {"id":"grades","title":"成绩","state":"ready","items":[{"title":"合成课","term":"乙","highlight":"0"}],
           "views":[{"term":"乙","metrics":[{"label":"均分","value":"72.5"}],"charts":[
           {"title":"均分","unit":"分","max":100,"points":[{"label":"乙","value":72.5},{"label":"甲","value":0}]}]}]}]}""")
        val part = report.sections.single()
        assertEquals(listOf(72.5, 0.0), part.chartsFor("乙").single().points.map { it.value })
        assertEquals("乙", part.items.single().term)
        assertEquals("2027-01-12", report.agenda.single().`when`)
    }

    @Test fun mergeProtectsOlderRecordsAndRebuildsSchedule() {
        val time = "2026-12-12T01:00:00Z"
        val exams = JwSection("exams", "考试", "ready", items = listOf(JwRecord("考试")),
            events = (1..9).map { JwEvent("exams", "第$it", "2026-12-1$it 10:00", "") })
        val grades = JwSection("grades", "成绩", "ready", items = listOf(JwRecord("合成课", fields = listOf(JwMetric("总评", "0")))))
        val report = JwReport(1, time, listOf(exams, grades))
        val full = requireNotNull(mergeJw(null, report, null))
        val scope = JwScope(listOf("exams"))
        val stale = requireNotNull(mergeJw(full, report.copy(sections = listOf(exams.copy(state = "expired", items = emptyList()))), scope))
        assertEquals(true, stale.sections.first().stale)
        assertEquals(time, stale.sections.first().readAt)
        assertEquals(false, stale.sections.last().stale)
        assertEquals("0", stale.sections.last().items.single().fields.single().value)
        val partial = exams.copy(state = "partial", events = exams.events!!.drop(2))
        val newer = requireNotNull(mergeJw(stale, report.copy(sections = listOf(partial)), scope))
        assertEquals("第9", newer.agenda.last().title)
        val cleared = requireNotNull(mergeJw(newer, report.copy(sections = listOf(exams.copy(state = "empty", items = emptyList()))), scope))
        assertEquals(0, cleared.agenda.size)
        assertEquals(0, cleared.sections.first().items.size)
    }

    @Test fun roomResultsNeverPersistAcrossRequests() {
        val scope = JwScope(listOf("rooms"), "2026-12-12", 5, 6)
        assertEquals(true, scope.valid())
        assertEquals(false, scope.copy(last = 3).valid())
        assertEquals(false, scope.copy(date = "2026-02-31").valid())
        val rooms = JwReport(1, "2026-12-12T01:00:00Z", listOf(JwSection("rooms", "空教室", "ready", items = listOf(JwRecord("A101")))))
        assertEquals(null, mergeJw(rooms, null, scope))
        assertEquals(null, mergeJw(null, rooms, JwScope(listOf("grades"))))
    }
}
