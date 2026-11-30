package com.furina.classtools

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import com.furina.classtools.data.push.PushChannels
import com.furina.classtools.data.push.PushStatusDiag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject

class ClassToolsApp : Application(), Configuration.Provider {

    private val foregroundTime = MutableStateFlow(0L)
    internal val openedAt = foregroundTime.asStateFlow()

    lateinit var container: AppContainer
        private set

    /** 是否已经安排过启动后的 OPPO PUSH init/register（只做一次）。 */
    private var pushInitScheduled = false

    /**
     * 2026-11-30 性能审计（android-03）：manifest 已移除 App Startup 的 WorkManagerInitializer，
     * 改由这里按需初始化。WorkManager 只在首次 `WorkManager.getInstance()` 时读取本配置
     * （AppContainer 后台协程首次 ensureScheduled / 提醒调度），不再占冷启动 ContentProvider 阶段主线程。
     */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        com.furina.classtools.widget.DesktopWidgets.refresh(this)
    }

    override fun onCreate() {
        super.onCreate()
        // android-05：固定「首屏让路窗口」起点（非首屏关键请求在进程启动 2s 后再发）。
        com.furina.classtools.perf.StartupWindow.markProcessStart()
        container = AppContainer(this)
        // 渠道创建是单次廉价 IPC（Android 8+ 缺渠道会静默丢推送），保持在启动早期。
        runCatching { PushChannels.ensureClassNoticeChannel(this) }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                foregroundTime.value = maxOf(System.currentTimeMillis(), foregroundTime.value + 1)
                schedulePushInitOnce()
            }
        })
        // 诊断 v2：全局未捕获异常 → 脱敏后落本机队列，启动/在线后补报 client_diag（契约 §2）。
        container.installGlobalCrashHandler()
        // 推送状态自检（2026-11-21）：登录后把 OPPO/vivo 注册状态 + 错误码上报一条 client_diag
        // （check=push_status，不含 token/学号），用于排查「ColorOS 真机收不到推送」时无需用户截图/连 adb。
        runCatching {
            PushStatusDiag.scheduleReport(
                scope = PushStatusDiag.appScope,
                context = this,
                session = { container.currentSession },
                reporter = container.clientDiagReporter,
                device = {
                    runCatching { container.deviceProbe.collectBase().deviceJson() }
                        .getOrDefault(JsonObject(emptyMap()))
                },
            )
        }
    }

    /**
     * OPPO PUSH（官方 SDK V4.0.0）：首帧后再 init/register。
     *
     * 2026-11-30 性能审计（android-04）：`onAppCreated` 链路包含厂商 SDK 类加载 + `isSupportPush` IPC +
     * `register`，原先直接在 Application.onCreate 主线程执行，占用首帧前时间（ColorOS 等设备每次冷启动）。
     * 现在等进程第一个 ON_START 后再延迟 [PUSH_INIT_DELAY_MS]，让首帧先完成；未配置密钥时内部仍安全跳过。
     */
    private fun schedulePushInitOnce() {
        if (pushInitScheduled) return
        pushInitScheduled = true
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            runCatching { container.oppoPushManager.onAppCreated() }
        }, PUSH_INIT_DELAY_MS)
    }

    private companion object {
        /** 首帧后再延迟多久初始化推送（毫秒；注册晚 1s 不影响收消息，失败重试由 manager 保证）。 */
        const val PUSH_INIT_DELAY_MS = 1_500L
    }
}
