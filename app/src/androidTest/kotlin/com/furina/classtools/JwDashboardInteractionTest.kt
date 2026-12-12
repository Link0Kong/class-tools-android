package com.furina.classtools

import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.furina.classtools.data.jw.JwDashboardRepository
import com.furina.classtools.data.network.ApiClient
import com.furina.classtools.data.network.ApiResponse
import com.furina.classtools.data.network.HttpTransport
import com.furina.classtools.ui.screens.jw.JwDashboardScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 仅在指定的离线模拟器运行，不创建班级会话，不访问学校。 */
class JwDashboardInteractionTest {
    @Test fun scopedReadAndIdentityChange() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("jwReview") == "yes")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assertEquals(1, Settings.Global.getInt(instrumentation.targetContext.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0))
        val device = UiDevice.getInstance(instrumentation)
        val calls = mutableListOf<String>()
        val repo = JwDashboardRepository(ApiClient("https://fixture.invalid/", "synthetic", transport = HttpTransport { req ->
            calls.add(req.url.substringAfterLast('/'))
            if (calls.last() == "jw_query_start_selected" && req.body.orEmpty().contains("""["exams"]"""))
                ApiResponse(200, """{"ok":true,"job_id":"fixture"}""")
            else if (calls.last() == "jw_query_status")
                ApiResponse(200, """{"ok":true,"status":"done","result":{"version":1,"fetchedAt":"2026-12-12T01:00:00Z",
                    "sections":[{"id":"exams","title":"考试安排","state":"ready","items":[
                    {"title":"合成考试","fields":[{"label":"座位","value":"A101"}]}]}]}}""")
            else ApiResponse(400)
        }))
        val owner = mutableStateOf("9999000001")
        fun tap(text: String) = requireNotNull(device.wait(Until.findObject(By.text(text)), 8000)) { text }.click()
        fun shown(text: String) = device.wait(Until.hasObject(By.text(text)), 5000)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    Surface(Modifier.systemBarsPadding()) { JwDashboardScreen(owner.value, repo, {}, {}) }
                }
            }
            tap("按需查询")
            tap("考试安排")
            val password = requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5000))
            password.click()
            device.waitForIdle()
            instrumentation.sendStringSync("synthetic")
            device.waitForIdle()
            tap("查询选中栏目")
            assertTrue("RPCs $calls", shown("查询完成"))
            tap("一键查全")
            if (!shown("合成考试")) device.swipe(520, 1600, 520, 600, 20)
            assertTrue(shown("合成考试"))
            assertTrue(shown("A101"))
            assertTrue(!device.hasObject(By.clazz("android.webkit.WebView")))
            assertEquals(listOf("jw_query_start_selected", "jw_query_status"), calls)
            device.pressBack()
            assertTrue(shown("学业概览"))
            scenario.onActivity { owner.value = "9999000002" }
            assertTrue(device.wait(Until.gone(By.text("学业概览")), 5000))
            assertTrue(!device.hasObject(By.text("合成考试")))
        }
    }
}
