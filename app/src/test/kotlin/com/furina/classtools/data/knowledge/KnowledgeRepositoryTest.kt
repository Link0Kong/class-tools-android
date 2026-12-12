package com.furina.classtools.data.knowledge

import com.furina.classtools.data.network.ApiResponse
import com.furina.classtools.data.network.HttpTransport
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class KnowledgeRepositoryTest {
    @Test fun shareUsesOnlyValidatedArticleAndCapability() {
        val shared = "https://tool.furina.fun/knowledge/?article=example&share=qa-share&theme=author"
        assertEquals("https://tool.furina.fun/knowledge/?native=1&article=example&share=qa-share", KnowledgeLinks.fromShare(shared))
        for (raw in listOf("http://tool.furina.fun/knowledge/", "https://tool.furina.fun:444/knowledge/",
            "https://user@tool.furina.fun/knowledge/", "https://tool.furina.fun/other/", "https://example.org/knowledge/")) {
            assertFalse(KnowledgeLinks.isStudioPage(raw))
        }
        assertNull(KnowledgeLinks.fromShare("https://tool.furina.fun/knowledge/?article=article%2Fbad"))
    }

    @Test fun sharedLabSurvivesBothRouteChecksWithoutCopyingUnrelatedFields() {
        val base = "https://tool.furina.fun/knowledge/?article=example&lab="
        val url = base + "a".repeat(1200 - base.length)
        assertEquals(url, KnowledgeLinks.fromShare(KnowledgeLinks.fromShare(url)!!))
        assertNull(KnowledgeLinks.fromShare(url + "a"))
        val route = KnowledgeLinks.fromShare(base + "a-B_c&notes=remove&block=plot")!!
        assertTrue(route.endsWith("&lab=a-B_c&block=plot"))
        assertFalse(route.contains("notes"))
        assertTrue(KnowledgeLinks.fromShare(base + "bad%2Fkey")!!.endsWith("&lab=invalid"))
    }

    @Test fun feedUsesCursorAndKeepsReasonAndFeedback() = runTest {
        val feed = KnowledgeRepository(HttpTransport { req ->
            val uri = java.net.URI(req.url)
            assertEquals("/knowledge-api/feed", uri.path)
            assertTrue(uri.rawQuery.contains("cursor=batch.30"))
            ApiResponse(200, """{"items":[{"id":"lesson","reason":"编辑精选"}],"total":2,"nextCursor":"batch.60"}""")
        }).list("", "for_you", 30, "fixture-session", "batch.30")
        assertEquals("编辑精选", feed.items.single().reason)
        assertEquals("batch.60", feed.nextCursor)
        val feedback = KnowledgeRepository(HttpTransport { req ->
            assertEquals("POST", req.method.wire)
            assertTrue(req.url.endsWith("/articles/lesson/dismiss"))
            assertEquals("""{"enabled":false}""", req.body)
            ApiResponse(200, """{"hidden":false}""")
        })
        feedback.dismiss("lesson", false, "fixture-session")
        assertTrue(KnowledgeLinks.reader(section = "notes").endsWith("#notes"))
    }

    @Test fun plazaSearchUsesSessionHeaderAndKeepsUnicodeQueryInOneParameter() = runTest {
        val repo=KnowledgeRepository(HttpTransport { req ->
            assertEquals("fixture-session",req.headers["X-Class-Token"])
            assertFalse(req.url.contains("fixture-session"))
            val url=java.net.URI(req.url)
            assertEquals("tool.furina.fun",url.host)
            assertEquals("/knowledge-api/articles",url.path)
            assertTrue(url.rawQuery.contains("%26"))
            ApiResponse(200, """{"items":[{"id":"lesson","title":"函数","author":"测试作者"}],"total":1}""")
        })
        val page=repo.list("数&理","latest",0,"fixture-session")
        assertEquals(1,page.total)
        assertEquals("函数",page.items.single().title)

        val public = KnowledgeRepository(HttpTransport { req ->
            assertEquals("fixture-session",req.headers["X-Class-Token"])
            assertTrue(req.url.endsWith("/articles/lesson"))
            ApiResponse(200, """{"scope":"public","share":"current-capability"}""")
        })
        assertEquals("https://tool.furina.fun/knowledge/?article=lesson&share=current-capability",
            public.shareLink(KnowledgeLinks.reader("lesson"),"fixture-session"))
    }

    @Test fun profileTreatsMissingCapabilityFlagAsDisabled() = runTest {
        val older = KnowledgeRepository(HttpTransport { req ->
            assertEquals("/knowledge-api/me", java.net.URI(req.url).path)
            ApiResponse(200, """{"sid":"99990002","canCreate":false}""")
        })
        assertFalse(older.profile("fixture-session").feedEnabled)

        val current = KnowledgeRepository(HttpTransport { ApiResponse(200, """{"feedEnabled":true}""") })
        assertTrue(current.profile("fixture-session").feedEnabled)
    }

    @Test fun missingRouteKeepsStatusForFallback() = runTest {
        val repo = KnowledgeRepository(HttpTransport { req ->
            assertEquals("/knowledge-api/feed", java.net.URI(req.url).path)
            ApiResponse(404, """{"error":{"code":"Not Found","message":"The requested URL was not found"}}""")
        })
        val failure = runCatching { repo.list("", "for_you", 0, "fixture-session") }.exceptionOrNull()
        assertTrue(failure is KnowledgeHttpException)
        assertEquals(404, (failure as KnowledgeHttpException).status)
        assertEquals("知识服务暂不可用（HTTP 404）", failure.message)
    }
}
