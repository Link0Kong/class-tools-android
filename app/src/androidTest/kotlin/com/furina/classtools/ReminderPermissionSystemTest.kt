package com.furina.classtools

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.furina.classtools.data.permission.AndroidPermissionController
import com.furina.classtools.data.reminder.ReminderGrouping
import com.furina.classtools.data.reminder.ReminderKind
import com.furina.classtools.data.reminder.ReminderTestNotification
import com.furina.classtools.ui.screens.settings.ReminderSettingsScreen
import com.furina.classtools.ui.theme.ClassToolsTheme
import java.util.regex.Pattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReminderPermissionSystemTest {
    @Test fun firstTestNotificationContinuesAfterSystemPermissionGrant() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as ClassToolsApp
        assumeTrue(Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
        val device = UiDevice.getInstance(instrumentation)
        val manager = app.getSystemService(NotificationManager::class.java)
        val testId = ReminderTestNotification.event(0).notificationId
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val controller = AndroidPermissionController(activity)
                    activity.setContent {
                        ClassToolsTheme(darkTheme = false) {
                            ReminderSettingsScreen({}, app.container.reminderSettingsStore, controller)
                        }
                    }
                }
                assertTrue("Notification settings did not open", device.wait(Until.hasObject(By.text("允许通知")), 10000))
                val testButton = By.text("发送测试通知")
                for (page in 0 until 12) {
                    if (device.hasObject(testButton)) break
                    val center = device.displayWidth / 2
                    device.swipe(center, device.displayHeight * 4 / 5, center, device.displayHeight / 3, 28)
                    device.waitForIdle()
                }
                requireNotNull(device.findObject(testButton)) { "Test notification button is missing" }.click()
                val allow = device.wait(Until.findObject(By.res(Pattern.compile(".*:id/permission_allow_button"))), 5000)
                assertNotNull("Expected the system notification permission prompt", allow)
                requireNotNull(allow).click()
                assertTrue(device.wait(Until.hasObject(By.text("测试通知已发送，请下拉通知中心查看")), 5000))
                val posted = manager.activeNotifications.single { it.id == testId }.notification
                assertEquals(ReminderTestNotification.TITLE, posted.extras.getString(Notification.EXTRA_TITLE))
            }
        } finally {
            manager.cancel(testId)
            manager.cancel(ReminderGrouping.summaryId(ReminderKind.SYSTEM_TEST))
        }
    }
}
