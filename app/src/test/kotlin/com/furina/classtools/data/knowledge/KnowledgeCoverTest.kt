package com.furina.classtools.data.knowledge

import android.app.Application
import com.furina.classtools.ui.screens.knowledge.KnowledgeCoverImages
import java.io.File
import java.util.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, instrumentedPackages = ["com.vivo.push.sdk"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KnowledgeCoverTest {
    @Test fun authenticatedBytesOnlyFromTheArticleWithNoRedirectOrExternalResource() = runTest {
        val item=KnowledgeItem("geometry","几何","","","", "asset:figure")
        assertNull(KnowledgeLinks.coverUrl(item.id, "/knowledge-api/articles/another/assets/figure"))
        assertNull(KnowledgeLinks.coverUrl(item.id, "https://example.org/figure"))
        val svg="""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 20 8"><rect width="20" height="8" fill="#008800"/></svg>"""
        var status=200
        val client=OkHttpClient.Builder().addInterceptor { chain ->
            val req=chain.request()
            assertEquals("fixture",req.header("X-Class-Token"))
            assertEquals("https://tool.furina.fun/knowledge-api/articles/geometry/assets/figure",req.url.toString())
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(status).message("fixture")
                .body(svg.toByteArray().toResponseBody("image/svg+xml".toMediaType()))
                .header("Content-Type","image/svg+xml").build()
        }.build()
        val preview=requireNotNull(KnowledgeCoverImages.load(item,"fixture",client))
        assertEquals(320,preview.width);assertEquals(128,preview.height);assertNotEquals(0,preview.getPixel(160,64))
        status=404;assertNull(KnowledgeCoverImages.load(item,"fixture",client))
        assertNull(KnowledgeCoverImages.decode("image/svg+xml",svg.replace("<rect","<image").toByteArray()))
        assertNull(KnowledgeCoverImages.decode("text/html",svg.toByteArray()))
        assertNull(KnowledgeCoverImages.decode("image/png",ByteArray(KnowledgeCoverImages.MAX_BYTES+1)))
    }

    @Test fun bundledAcceptanceCoversRenderAsNativeBitmaps() {
        val directory=generateSequence(File(System.getProperty("user.dir"))){it.parentFile}.take(4)
            .map{it.resolve("web/docs/knowledge-studio/lessons")}.firstOrNull{it.isDirectory}
        assumeNotNull(directory)  // The independent Android checkout may not include the web acceptance corpus.
        val lessons=requireNotNull(directory).listFiles { file -> file.extension=="json" }!!.sorted()
        assertEquals(6,lessons.size)
        for(file in lessons) {
            val doc=Json.parseToJsonElement(file.readText()).jsonObject
            val key=doc.getValue("cover").jsonPrimitive.content.removePrefix("asset:")
            val resource=doc.getValue("exchangeAssets").jsonArray.map{it.jsonObject}.single{it["id"]?.jsonPrimitive?.content==key}
            val bytes=Base64.getDecoder().decode(resource.getValue("data").jsonPrimitive.content)
            val bitmap=requireNotNull(KnowledgeCoverImages.decode(resource.getValue("mime").jsonPrimitive.content,bytes)){file.name}
            assertEquals(320,bitmap.width);assertEquals(128,bitmap.height)
            val colors=mutableSetOf<Int>()
            for(x in 0 until bitmap.width step 4)for(y in 0 until bitmap.height step 4)colors+=bitmap.getPixel(x,y)
            assertTrue(file.name,colors.size>2)
        }
    }
}
