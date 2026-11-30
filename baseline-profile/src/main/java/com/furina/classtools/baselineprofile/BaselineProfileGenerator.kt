package com.furina.classtools.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 生成班级工具站应用级 Baseline Profile。
 *
 * 2026-11-30 性能审计（android-02）：原生成器只 `startActivityAndWait + sleep(1s)`，在没有登录态的
 * 模拟器上只能采到「启动页/身份门禁」；实测生成产物里 MainNavHost/HomeScreen/RootTabs 规则为 0，
 * 工作台首帧仍靠 JIT。现在拆成两个采集块：
 * - [startup]：冷启动路径（标记 includeInStartupProfile=true，供 startup-prof.txt 子集）；
 * - [mainScreens]：登录态下的主界面交互（工作台滚动 + 三个 Tab），不标记 startup。
 *
 * 生成前置：模拟器/真机**先手动用测试身份（3260799999 / 测试账号）登录一次**，会话会持久化，
 * 之后 `startActivityAndWait` 直接落在主界面；未登录时 [mainScreens] 会跳过交互（不失败，
 * 但主界面规则为 0，发版前必须按 docs/BASELINE_PROFILE.md §2 断言规则数 >0）。
 *
 * 运行：`gradlew :app:generateBaselineProfile`（需要已连接/启动的模拟器，API 33+）。
 * 产物写入 `app/src/release/generated/baselineProfiles/`（saveInSrc=true）。
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun startup() {
        rule.collect(packageName = PACKAGE_NAME, includeInStartupProfile = true) {
            pressHome()
            startActivityAndWait()
            device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).depth(0)), 5_000)
            // 首屏稳定后再采集一小段，覆盖 Compose 首帧与首屏数据绑定。
            Thread.sleep(1_000)
        }
    }

    /**
     * 工作台 / 工具 / 我的 三条主界面路径（覆盖 MainNavHost、RootTabs、HomeScreen、ProfileScreen）。
     *
     * 全部交互 best-effort：Compose 语义树在不同版本/语言下可能拿不到节点，失败只跳过该步，
     * 不影响 profile 生成任务本身。
     */
    @Test
    fun mainScreens() {
        rule.collect(packageName = PACKAGE_NAME, includeInStartupProfile = false) {
            pressHome()
            startActivityAndWait()
            device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).depth(0)), 8_000)
            // 未登录（身份门禁）时这里等不到工作台底栏，直接结束本次采集。
            if (!device.hasObject(By.text(WORKBENCH_TAB))) return@collect
            // 等工作台首屏数据与卡片稳定。
            Thread.sleep(1_500)
            // 上滑工作台：覆盖卡片列表/悬浮玻璃条/Haze 源的滚动与重组路径。
            repeat(2) {
                runCatching {
                    device.swipe(
                        device.displayWidth / 2,
                        device.displayHeight * 3 / 4,
                        device.displayWidth / 2,
                        device.displayHeight / 3,
                        30,
                    )
                }
                Thread.sleep(500)
            }
            // 切 Tab：AllToolsScreen → ProfileScreen → 回工作台。
            switchTab("工具")
            switchTab("我的")
            switchTab(WORKBENCH_TAB)
            Thread.sleep(1_000)
        }
    }

    /** best-effort 点击底栏 Tab（找不到节点/无变化都跳过）。 */
    private fun androidx.benchmark.macro.MacrobenchmarkScope.switchTab(label: String) {
        runCatching {
            device.findObject(By.text(label))?.click()
        }
        Thread.sleep(800)
    }

    private companion object {
        const val PACKAGE_NAME = "com.furina.classtools"
        const val WORKBENCH_TAB = "工作台"
    }
}
