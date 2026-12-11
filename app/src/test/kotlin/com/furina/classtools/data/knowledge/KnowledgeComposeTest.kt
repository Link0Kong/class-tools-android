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
import java.util.concurrent.atomic.AtomicInteger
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
import org.robolectric.android.controller.ActivityController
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
        val transport = fixture { path ->
            when (path) {
                "me" -> """{"sid":"99990002"}"""
                "articles/fixture" -> FIXTURE_ARTICLE
                "feed" -> """{"items":[]}"""
                "articles/fixture/read",
                "articles/fixture/access" -> """{"version":1}"""
                else -> null
            }
        }
        val controller = start(transport)
        try {
            val flip = awaitText(controller.get(), "查看答案")
            assertTrue(flip.config[SemanticsActions.OnClick].action!!.invoke())
            awaitText(controller.get(), "米每秒")
        } finally {
            stop(controller, transport)
        }
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun missingFeedRouteDoesNotShow404ToTheReader() {
        val feedCalls = AtomicInteger()
        val transport = fixture { path ->
            when (path) {
                "me" -> """{"sid":"99990002"}"""
                "articles/fixture" -> FIXTURE_ARTICLE
                "feed" -> {
                    feedCalls.incrementAndGet()
                    throw FixtureStatus(
                        404,
                        """{"error":{"code":"Not Found","message":"The requested URL was not found on the server."}}""",
                    )
                }
                "articles/fixture/read",
                "articles/fixture/access" -> """{"version":1}"""
                else -> null
            }
        }
        val controller = start(transport)
        try {
            awaitText(controller.get(), "原生课程")
            // 旧版服务的 404 不能让读者看到：相关阅读应静默降级为空列表。
            val deadline = System.nanoTime() + 2_000_000_000L
            while (System.nanoTime() < deadline) {
                val shown = labeled(controller.get()).map { it.first }
                assertFalse("读者不应看到旧版服务的 404：$shown", shown.any { it.contains("404") || it.contains("not found", true) })
                Thread.sleep(16)
            }
            assertEquals(1, feedCalls.get())
        } finally {
            stop(controller, transport)
        }
    }

    private class FixtureStatus(val code: Int, val body: String) : Exception()

    private fun fixture(routes: (String) -> String?): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                check(request.url.host == "tool.furina.fun")
                check(request.header("X-Class-Token") == "fixture-reader")
                val path = request.url.encodedPath.removePrefix("/knowledge-api/")
                val body =
                    try {
                        routes(path) ?: error("Unexpected fixture route $path")
                    } catch (status: FixtureStatus) {
                        return@addInterceptor response(request, status.code, status.body)
                    }
                response(request, 200, body)
            }
            .build()

    private fun response(request: okhttp3.Request, code: Int, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Not Found")
            .body(body.toResponseBody())
            .build()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun start(transport: OkHttpClient): ActivityController<ComponentActivity> {
        val reader = KnowledgeReaderApi("fixture-reader", transport)
        val session = Session("99990002", "测试读者", "fixture-reader")
        Dispatchers.setMain(Handler(Looper.getMainLooper()).asCoroutineDispatcher())
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(FRAME)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setContent {
            NativeKnowledgeReader(
                session,
                "https://tool.furina.fun/knowledge/?article=fixture",
                reader,
                Dispatchers.Unconfined,
            ) {}
        }
        return controller
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun stop(controller: ActivityController<ComponentActivity>, transport: OkHttpClient) {
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        Dispatchers.resetMain()
        ShadowChoreographer.setPaused(false)
        transport.dispatcher.executorService.shutdown()
        transport.connectionPool.evictAll()
    }

    private fun roots(view: View): List<RootForTest> =
        when (view) {
            is RootForTest -> listOf(view)
            is ViewGroup -> (0 until view.childCount).flatMap { roots(view.getChildAt(it)) }
            else -> emptyList()
        }

    private fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodes)

    private fun labeled(activity: ComponentActivity): List<Pair<String, SemanticsNode>> {
        val decor = activity.window.decorView
        ShadowSystemClock.advanceBy(FRAME)
        shadowOf(Looper.getMainLooper()).idle()
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, 800, 1600)
        return roots(decor)
            .flatMap { nodes(it.semanticsOwner.rootSemanticsNode) }
            .mapNotNull { node ->
                node.config
                    .getOrNull(SemanticsProperties.Text)
                    ?.joinToString(" ") { it.text }
                    ?.let { it to node }
            }
    }

    private fun awaitText(activity: ComponentActivity, text: String): SemanticsNode {
        val deadline = System.nanoTime() + 35_000_000_000L
        var seen = emptyList<String>()
        while (System.nanoTime() < deadline) {
            val labeled = labeled(activity)
            labeled.firstOrNull { it.first.contains(text) }?.let { return it.second }
            seen = labeled.map { it.first }
            Thread.sleep(16)
        }
        error("Missing $text in $seen")
    }

    private companion object {
        val FRAME: Duration = Duration.ofMillis(16)
        const val FIXTURE_ARTICLE =
            """{"id":"fixture","version":1,"document":{"title":"原生课程","blocks":[{"id":"one","type":"flashcards","version":1,"props":{"cards":[{"front":"速度单位","back":"米每秒"}]}}]}}"""
    }
}
