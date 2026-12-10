package com.furina.classtools.data.knowledge

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.*
import com.furina.classtools.data.session.Session
import com.furina.classtools.ui.screens.knowledge.NativeKnowledgeReader
import com.furina.classtools.ui.screens.knowledge.knowledgePoster
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [28],
    application = Application::class,
    qualifiers = "zh-w800dp-h1600dp-port-mdpi",
    instrumentedPackages = ["com.vivo.push.sdk"],
)
class KnowledgeComposeTest {
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun nativePosterProducesRequestedPngDimensions() {
        val bytes =
            knowledgePoster(
                """<svg xmlns="http://www.w3.org/2000/svg" width="80" height="60"><rect width="80" height="60" fill="#226677"/></svg>"""
            )
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(80, bitmap.width)
        assertEquals(60, bitmap.height)
        assertEquals(android.graphics.Color.rgb(34, 102, 119), bitmap.getPixel(40, 30))
        bitmap.recycle()
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun opensArticleAndChecksAnswerThroughComposeControls() {
        val transport =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    check(request.url.host == "tool.furina.fun")
                    check(request.header("X-Class-Token") == "fixture-reader")
                    val data =
                        when (request.url.encodedPath.removePrefix("/knowledge-api/")) {
                            "me" -> """{"sid":"99990002"}"""
                            "articles/fixture" ->
                                """{"id":"fixture","version":1,"document":{"title":"原生课程","blocks":[{"id":"one","type":"flashcards","version":1,"props":{"cards":[{"front":"速度单位","back":"米每秒"}]}}]}}"""
                            "feed" -> """{"items":[]}"""
                            "articles/fixture/read",
                            "articles/fixture/access" -> """{"version":1}"""
                            else -> error("Unexpected fixture route")
                        }
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(data.toResponseBody())
                        .build()
                }
                .build()
        val reader = KnowledgeReaderApi("fixture-reader", transport)
        val session = Session("99990002", "测试读者", "fixture-reader")
        Dispatchers.setMain(Handler(Looper.getMainLooper()).asCoroutineDispatcher())
        ShadowChoreographer.setPaused(true)
        val frame = Duration.ofMillis(16)
        ShadowChoreographer.setFrameDelay(frame)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.setContent {
            NativeKnowledgeReader(
                session,
                "https://tool.furina.fun/knowledge/?article=fixture",
                reader,
                Dispatchers.Unconfined,
            ) {}
        }
        fun roots(view: View): List<RootForTest> =
            when (view) {
                is RootForTest -> listOf(view)
                is ViewGroup -> (0 until view.childCount).flatMap { roots(view.getChildAt(it)) }
                else -> emptyList()
            }
        fun nodes(node: SemanticsNode): List<SemanticsNode> =
            listOf(node) + node.children.flatMap(::nodes)
        fun find(text: String): SemanticsNode {
            val decor = activity.window.decorView
            val deadline = System.nanoTime() + 35_000_000_000L
            var labels = emptyList<String>()
            while (System.nanoTime() < deadline) {
                ShadowSystemClock.advanceBy(frame)
                shadowOf(Looper.getMainLooper()).idle()
                decor.measure(
                    View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
                )
                decor.layout(0, 0, 800, 1600)
                val tree = roots(decor).flatMap { nodes(it.semanticsOwner.rootSemanticsNode) }
                val labeled =
                    tree.mapNotNull { n ->
                        n.config
                            .getOrNull(SemanticsProperties.Text)
                            ?.joinToString(" ") { it.text }
                            ?.let { it to n }
                    }
                labeled
                    .firstOrNull { it.first.contains(text) }
                    ?.let {
                        return it.second
                    }
                labels = labeled.map { it.first }
                Thread.sleep(16)
            }
            error("Missing $text in $labels")
        }
        try {
            val flip = find("查看答案")
            assertTrue(flip.config[SemanticsActions.OnClick].action!!.invoke())
            find("米每秒")
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            Dispatchers.resetMain()
            ShadowChoreographer.setPaused(false)
            transport.dispatcher.executorService.shutdown()
            transport.connectionPool.evictAll()
        }
    }
}
