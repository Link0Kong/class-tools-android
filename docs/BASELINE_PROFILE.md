# 应用级 Baseline Profile（Android v4.22.0 起）

> 目标：把启动与首屏热点方法随 APK 一起下发，让 ART 在安装后的后台编译阶段提前 AOT 编译，
> 减少冷启动解释执行。库级 profile（AndroidX/Compose 自带）此前已合并；本文件记录**应用级** profile 的生成链路。

## 1. 工程结构（v4.22.0）

```
android-class-tools/
├── app/
│   └── src/release/generated/baselineProfiles/
│       ├── baseline-prof.txt   # 生成产物（约 1.86 MB 文本，18,166 条规则，其中 908 条 app 自身）
│       └── startup-prof.txt    # 启动专用 profile（同一批规则，includeInStartupProfile=true）
├── baseline-profile/           # com.android.test 模块（BaselineProfileGenerator）
│   └── src/main/java/com/furina/classtools/baselineprofile/BaselineProfileGenerator.kt
├── app/build.gradle.kts        # androidx.baselineprofile 插件 + baselineProfile { saveInSrc=true; automaticGenerationDuringBuild=false }
├── build.gradle.kts            # 插件声明 apply false
├── settings.gradle.kts         # include(":baseline-profile")
└── gradle/libs.versions.toml   # baselineprofile=1.5.0 / benchmarkMacro=1.5.0 / test deps
```

`app/src/release/generated/baselineProfiles/*.txt` 是**签入源码树的生成产物**（与官方模板一致，变更时按需重生成并提交）。

## 2. 重新生成

前置：连接/启动模拟器（API 33+，本项目用 ct-api37），debug 可安装。

先确认设备在线且 API 级别够（2026-11-30 审计复核补充）：

```powershell
adb devices                              # 期望一行 `emulator-xxxx  device`
adb shell getprop ro.build.version.sdk   # 期望 ≥ 33
```

确认生成任务存在（不跑采集，只解析任务图）：

```powershell
.\gradlew.bat :app:generateBaselineProfile --dry-run --offline --console=plain
```

> 不要用 `.\gradlew.bat :app:tasks --all` 查这个任务：本项目 release 变体关闭了 unitTest，
> Compose Preview 的 `generateReleaseComposePreviewRunfiles` 会让 `:app:tasks --all` 直接失败
> （与 Baseline Profile 无关）；`--dry-run` 可稳定列出 `:app:generateBaselineProfile`。

```powershell
$env:JAVA_HOME='C:\AndroidToolchain\jdk17'
$env:ANDROID_HOME='C:\AndroidToolchain\sdk'
cd <项目根>
.\gradlew.bat :app:generateBaselineProfile --console=plain
```

完成后自动写入 `app/src/release/generated/baselineProfiles/`；改动了启动路径/主题/首屏结构后建议重跑（约 3–5 分钟，含 nonMinifiedRelease 构建 + 模拟器采集）。

### 2.1 采集前先登录（2026-11-30 起，主界面规则必需）

2026-11-30 性能审计（android-02）实测：旧 profile 里 `MainNavHost` / `HomeScreen` / `RootTabs` /
`HomeRefresh` 规则均为 **0 条**，因为生成器在无登录态的模拟器上只采到启动页 + 身份门禁。
`BaselineProfileGenerator` 现已拆成两块：

- `startup`（`includeInStartupProfile=true`）→ 只进 `startup-prof.txt`（冷启动子集）；
- `mainScreens`（`includeInStartupProfile=false`）→ 进 `baseline-prof.txt`：工作台首屏等待 + 滚动 +
  切「工具 / 我的」Tab，覆盖 MainNavHost / RootTabs / HomeScreen / ProfileScreen。

采集主界面的前置：**先在该模拟器用测试身份登录一次**（学号 `3260799999`、姓名 `测试账号`；
AGENTS.md 约定测试身份，勿用真实账号）。会话写入本机 SessionStore 后会持久化，
之后 `startActivityAndWait` 直接落在工作台，`mainScreens` 才能采到主界面。
未登录时 `mainScreens` 会自动跳过交互（不失败，但主界面规则仍为 0）。

### 2.2 生成后必须断言主界面规则 > 0

```powershell
cd app/src/release/generated/baselineProfiles
Select-String -Path baseline-prof.txt -Pattern 'MainNavHost|HomeScreen|RootTabs|HomeRefresh' -SimpleMatch |
    Group-Object { $_.Line.Split('->')[0] } | Select-Object Name,Count
```

期望：`MainNavHost` / `HomeScreen` / `RootTabs` 各有 >0 条（数量随 UI 结构变化，不设死值）。
若为 0：确认模拟器已登录并重跑；`startup-prof.txt` 应只是 `baseline-prof.txt` 的子集
（两者此前字节完全相同，说明 startup 未做子集，重生成后需确认 startup 明显更小）。

再核对两个产物大小/条数（startup 应明显小于 baseline，且 baseline 含主界面规则）：

```powershell
Get-ChildItem app/src/release/generated/baselineProfiles | Select-Object Name,Length
(Get-Content app/src/release/generated/baselineProfiles/baseline-prof.txt).Count
(Get-Content app/src/release/generated/baselineProfiles/startup-prof.txt).Count
```

生成规则（`BaselineProfileGenerator.kt`）：
- `startup`：`pressHome(); startActivityAndWait(); wait(pkg 根节点); sleep(1000)`，标记 startup；
- `mainScreens`：启动后等工作台 → 上滑 2 次 → 切「工具/我的/工作台」，不标记 startup（best-effort）。

### 2.3 无设备时

本次（2026-11-30）审计修复只更新了生成器与本文档，**未重新采集**（无可用模拟器/真机），
`app/src/release/generated/baselineProfiles/*.txt` 仍是 2026-11-12 的旧产物（主界面 0 条）。
发版前请在已登录测试身份的模拟器上重跑 §2，并完成 §2.2 断言。

## 3. 构建产物与验证

- v4.22.0 Release：**2,987,256 B**（比 v4.21.0 的 2,856,126 B 增加约 131 KB，主要是二进制 profile）；APK 内 `assets/dexopt/baseline.prof` + `baseline.profm` + ProfileInstaller 均在。
- 单测：**1065/0**；快速 E2E：**43/0**（见报告）。
- ProfileInstaller 运行确认：logcat 出现 `ProfileInstaller: Installing profile for com.furina.classtools`。

### 冷启动测量（模拟器 ct-api37，force-stop 后 `am start -W` 各 5 次）

| 场景 | 各次 (ms) | 中位数 |
|---|---|---|
| v4.21.0（无应用级 profile，默认 verify 编译） | 716, 780, 800, 768, 784 | **780** |
| v4.22.0（应用级 profile，安装后默认 verify 编译） | 914, 854, 784, 743, 766 | **784** |
| v4.22.0 + 强制 `cmd package compile -m speed-profile -f`（模拟后台 AOT 完成） | 795, 709, 766, 750, 707 | **750** |
| v4.21.0 + 强制 `cmd package compile -m verify -f`（对照组） | 843, 801, 755, 860, 879 | **843** |

结论（如实）：
- **ProfileInstaller 安装后，系统后台 dexopt 通常仍是 `verify` 过滤**（模拟器不会立即后台 AOT），所以「刚安装完」的冷启动差异不明显。
- 强制按 profile 做 `speed-profile` 编译后，冷启动中位数 **750ms vs 843ms（约 -11%）**，证明 profile 在真机后台编译完成后有效；真机效果依赖系统 idle 编译时机，通常首日夜间完成。
- 测量受模拟器负载影响，绝对数值不代表真机。

## 4. 已知限制 / 注意事项

- `app/src/release/generated/` 为生成目录，勿手改；重生成会整体替换。
- **（2026-11-30）当前签入的 profile 已过期且未覆盖主界面**：最后生成于 2026-11-12；
  审计实测 MainNavHost/HomeScreen/RootTabs/HomeRefresh 规则均为 0，且 startup-prof 与
  baseline-prof 字节相同（1,801,566 B）。生成器已补主界面采集块，但本次无采集设备，
  **deferred**：发版前按 §2.1 登录 + §2.2 断言重生成并提交。
- `mainScreens` 依赖 UIAutomator 找 Compose 底栏文本（工作台/工具/我的）；若某版本语义树
  变化导致找不到，会静默跳过该步（生成不失败，但覆盖下降），请在 §2.2 断言里发现。
- 构建耗时增加：`assembleRelease` 不触发采集，但首次构建会多编译 `nonMinifiedRelease`
  变体（用于采集），约 +1–2 分钟；日常 `assembleRelease` 无需接入采集步骤。
- 若 CI 无设备，保留已签入的 profile 即可，不要设置 `automaticGenerationDuringBuild=true`。
- 版本升级 AGP/插件时，若 baselineprofile 插件不兼容会先报配置错误；回退方案：移除插件与
  `:baseline-profile` 模块、删除 generated 目录，库级 profile 仍随 AAR 合并。
