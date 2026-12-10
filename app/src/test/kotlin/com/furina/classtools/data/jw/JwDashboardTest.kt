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
    }
}
