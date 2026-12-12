package com.furina.classtools.data.knowledge

import org.junit.Assert.*
import org.junit.Test

class KnowledgeCompatibilityTest {
    @Test fun olderServiceHidesRecommendationsAndPersonalEntries() {
        assertEquals(
            listOf("latest", "recommended", "popular", "recent", "bookmarks", "history"),
            knowledgeViews(false).map { it.first },
        )
        assertEquals("最新", knowledgeViews(false).first().second)

        assertTrue(knowledgeViews(true).any { it.first == "for_you" })
        assertTrue(knowledgeViews(null).any { it.first == "for_you" })
    }

    @Test fun onlyMissingRecommendationRouteFallsBack() {
        assertEquals("latest", knowledgeFallbackView("for_you", KnowledgeHttpException(404, "缺少接口")))
        assertNull(knowledgeFallbackView("for_you", KnowledgeHttpException(500, "服务故障")))
        assertNull(knowledgeFallbackView("latest", KnowledgeHttpException(404, "没有文章")))
        assertNull(knowledgeFallbackView("bookmarks", KnowledgeHttpException(404, "缺少接口")))
    }
}
