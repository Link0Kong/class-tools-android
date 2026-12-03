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
}
