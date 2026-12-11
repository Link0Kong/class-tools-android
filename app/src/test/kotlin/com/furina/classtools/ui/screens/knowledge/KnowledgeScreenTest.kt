package com.furina.classtools.ui.screens.knowledge

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.furina.classtools.data.knowledge.KnowledgeRepository
import com.furina.classtools.data.network.ApiResponse
import com.furina.classtools.data.network.HttpTransport
import com.furina.classtools.data.session.Session
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
class KnowledgeScreenTest {
    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun missingFeedRouteFallsBackToArticlesWithoutShowing404() {
        val feeds = AtomicInteger()
        val articles = AtomicInteger()
        val transport =
            HttpTransport { request ->
                when (java.net.URI(request.url).path) {
                    "/knowledge-api/me" -> ApiResponse(200, """{"sid":"99990002","feedEnabled":true}""")
                    "/knowledge-api/feed" -> {
                        feeds.incrementAndGet()
                        ApiResponse(
                            404,
                            """{"error":{"code":"Not Found","message":"The requested URL was not found on the server."}}""",
                        )
                    }
                    "/knowledge-api/articles" -> {
                        articles.incrementAndGet()
                        ApiResponse(
                            200,
                            """{"items":[{"id":"lesson","title":"旧版服务文章","author":"测试作者"}],"total":1}""",
                        )
                    }
                    else -> error("Unexpected fixture route ${request.url}")
                }
            }
        Dispatchers.setMain(Handler(Looper.getMainLooper()).asCoroutineDispatcher())
        ShadowChoreographer.setPaused(true)
        val frame = Duration.ofMillis(16)
        ShadowChoreographer.setFrameDelay(frame)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.setContent {
            KnowledgeScreen(
                Session("99990002", "测试读者", "fixture-reader"),
                {},
                null,
                KnowledgeRepository(transport),
            )
        }
        fun roots(view: View): List<RootForTest> =
            when (view) {
                is RootForTest -> listOf(view)
                is ViewGroup -> (0 until view.childCount).flatMap { roots(view.getChildAt(it)) }
                else -> emptyList()
            }
        fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodes)
        fun labels(): List<String> {
            val decor = activity.window.decorView
            ShadowSystemClock.advanceBy(frame)
            shadowOf(Looper.getMainLooper()).idle()
            decor.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
            )
            decor.layout(0, 0, 800, 1600)
            return roots(decor)
                .flatMap { nodes(it.semanticsOwner.rootSemanticsNode) }
                .mapNotNull { n ->
                    n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
                }
        }
        fun awaitText(text: String) {
            val deadline = System.nanoTime() + 35_000_000_000L
            var seen = emptyList<String>()
            while (System.nanoTime() < deadline) {
                seen = labels()
                if (seen.any { it.contains(text) }) return
                Thread.sleep(16)
            }
            error("Missing $text in $seen")
        }
        try {
            awaitText("旧版服务文章")
            assertEquals(1, feeds.get())
            assertTrue(articles.get() >= 1)
            val shown = labels()
            assertFalse(shown.any { it.contains("404") || it.contains("知识服务暂不可用") })
            assertFalse(shown.any { it.contains("为你推荐") })
            assertFalse(shown.any { it.contains("阅读偏好") })
        } finally {
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            Dispatchers.resetMain()
            ShadowChoreographer.setPaused(false)
        }
    }
}
