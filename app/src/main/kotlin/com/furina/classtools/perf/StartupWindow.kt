package com.furina.classtools.perf

import android.os.SystemClock
import kotlinx.coroutines.delay

/**
 * 冷启动「首屏让路窗口」（2026-11-30 性能审计 android-05）。
 *
 * 背景：冷启动 0–3s 内约 12–14 个 HTTP 请求并发（更新检查、远程配置、userdata、班级名单、成绩、
 * 作业、课表、通知、待办、首页文案、天气、推送诊断…）。其中首屏渲染真正依赖的是 userdata/课表/
 * 作业/通知/成绩/待办/电量；更新检查、首页文案/天气、推送诊断、访问与诊断补报、班级名单预热等
 * 都不是首屏必需，却会与首屏数据抢同一 OkHttp Dispatcher/连接池与网络唤醒。
 *
 * 本对象只提供**发出时机**的统一闸门：进程启动后 [FIRST_SCREEN_WINDOW_MS] 内，非首屏关键请求
 * 挂起到窗口结束（可再叠加 [awaitFirstScreenWindow] 的 extraDelayMs 做二级错峰）；窗口之后立即
 * 返回。请求内容、超时、失败兜底与业务时序（如「每次冷启动检查一次更新」）均不改变，弱网下这些
 * 请求仍会发出，仅晚于首屏数据。
 *
 * 起点由 [com.furina.classtools.ClassToolsApp.onCreate] 首行 [markProcessStart] 固定，避免首个
 * 使用点较晚导致窗口漂移。
 */
internal object StartupWindow {

    /** 首屏窗口：进程启动后这段时间只留给首屏数据请求（毫秒）。 */
    const val FIRST_SCREEN_WINDOW_MS = 2_000L

    @Volatile
    private var startedAt = 0L

    /** 固定窗口起点（Application.onCreate 首行调用；重复调用无副作用）。 */
    fun markProcessStart() {
        if (startedAt == 0L) startedAt = SystemClock.elapsedRealtime()
    }

    /** 进程启动后经过的毫秒数。 */
    private fun elapsedMillis(): Long {
        markProcessStart()
        return (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
    }

    /**
     * 挂起到「进程启动 + [FIRST_SCREEN_WINDOW_MS] + [extraDelayMs]」。
     *
     * - 窗口内调用：挂起剩余时间；窗口外调用：立即返回（不产生任何周期性延迟）。
     * - [extraDelayMs] 用于在窗口之后进一步错峰（更新检查 +3s、推送诊断 +6s 等）。
     */
    suspend fun awaitFirstScreenWindow(extraDelayMs: Long = 0L) {
        val target = FIRST_SCREEN_WINDOW_MS + extraDelayMs.coerceAtLeast(0L)
        val remaining = target - elapsedMillis()
        if (remaining > 0L) delay(remaining)
    }
}
