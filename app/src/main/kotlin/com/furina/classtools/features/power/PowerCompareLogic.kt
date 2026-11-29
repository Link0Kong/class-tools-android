package com.furina.classtools.features.power

import com.furina.classtools.data.power.PowerCompareRange
import com.furina.classtools.data.power.PowerRange
import com.furina.classtools.data.power.PowerStats
import com.furina.classtools.data.power.PowerPoint
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 自然周期中的一个比较窗口（含闭开边界：[start, end)）。 */
data class PowerCompareWindow(
    val label: String,
    val start: Long,
    val end: Long,
) {
    val durationMillis: Long get() = (end - start).coerceAtLeast(0L)
}

/**
 * 同期比较的**取数来源**（对齐网页 `POWER.cmpSource`）：
 *
 * - 24h：直接用已加载的 7d 窗口（含昨日同一时段）；
 * - 7d：慢频房（13/16 日更）用已加载的 30d，其它楼栋按需补拉隐藏的 14d；
 * - 30d：按需补拉隐藏的 70d（覆盖上月同期）。
 *
 * [loadedRange] 非空 = 已加载区间（UI 直接从历史表取）；[hiddenRange] 非空 = 需仓库补拉。
 */
data class PowerCompareSource(
    val key: String,
    val windowMs: Long,
    val loadedRange: PowerRange? = null,
    val hiddenRange: PowerCompareRange? = null,
)

/**
 * 自然周期同期比较结果（电费 tile 徽标用）。
 *
 * - [available]=false 时 UI 显示「同期数据不足」弱提示（历史不足/无有效用电，不硬凑）；
 * - [percent] 为「当前周期用电 vs 上一周期用电」的变化百分比（正=用电更多）；
 * - [label] 固定「较昨日同期 / 较上周同期 / 较上月同期」；
 * - [basisText] 自带比较基准，如「今日 2.98 度」（消除 tile 滚动窗口与自然周期口径的误读）；
 * - [title] 说明两侧时段（如「今日 00:00–21:00 vs 昨日 00:00–21:00」）；
 * - [currentCoverage]/[previousCoverage] 仅保留真实采样跨度诊断，**不再参与有效性判定**。
 */
data class PowerCompareResult(
    val range: PowerRange,
    val available: Boolean,
    val label: String,
    val percent: Double? = null,
    val currentUse: Double? = null,
    val previousUse: Double? = null,
    val currentWindow: PowerCompareWindow,
    val previousWindow: PowerCompareWindow,
    val currentCoverage: Double = 0.0,
    val previousCoverage: Double = 0.0,
    val reason: String? = null,
    val title: String = "",
    val basisText: String? = null,
) {
    /** 徽标文案：`+12.3%` / `-4.5%`；不可比较时 null。 */
    val badgeText: String?
        get() = if (available) percent?.let { PowerCompareLogic.formatPercent(it) } else null
}

/**
 * 电费「自然周期同期比较」纯逻辑（五端口径见 `web/tools/tests/power_compare_spec.md` v2）。
 *
 * 口径：
 * - 24h：今日 00:00–现在 vs 昨日 00:00–昨日同一时刻；
 * - 7d：本周一 00:00–现在 vs 上周一 00:00–上周同一时刻；
 * - 30d：本月 1 日 00:00–现在 vs 上月 1 日 00:00–上月同一日同时刻（月末无同日按月末）；
 * - 有效性（2026-11-29 起替代旧「两侧覆盖 ≥35%」判定）：最短窗口 + 两侧 ≥2 点 +
 *   首末点贴合窗口边界 + 窗口内无超过 gapTol 的断档 + 用电下限；
 * - `gapTol = max(1h, 3 × 中位采样间隔)`，中位数取该档**整个取数窗口**：
 *   实时房 30min → 1.5h（同步中断 2h 即隐藏）；慢频房日更 → ≈72h（日更点不误判断采）；
 * - 用电 = 窗口内真实采样下降和（**不插值**，忽略充值上升/噪声与异常扣减），与网页 `deriveRange` 同口径；
 * - 取数窗口与网页 `POWER.cmpSource` 同口径（见 [compareSource]：隐藏 14d/70d 按需补拉）；
 * - 现网 power_history 只有约 6 天 → 上周/上月比较通常不可用，数据积累后自动出现（不硬凑）。
 *
 * 另外提供 13/16 号楼隐藏 24h 区间的规则 helper：[showRange] / [normRange]。
 */
object PowerCompareLogic {

    /** 相邻采样下降超过该值才算有效用电（与 web/mp `CH` 同口径，忽略噪声）。 */
    const val MIN_DELTA: Double = 0.005

    /** 本期（当前周期）最小有效用电：`cur.drop ≥ 0.05` 度。 */
    const val MIN_CURRENT_USAGE: Double = 0.05

    /** 上一周期最小有效用电：`prev.drop ≥ 0.10` 度。 */
    const val MIN_PREVIOUS_USAGE: Double = 0.10

    /** 断档容忍下限：`gapTol = max(1h, 3×中位采样间隔)`。 */
    const val GAP_TOL_MIN_MS: Long = 3_600_000L

    /** 取数完成但仍不可比时的弱提示（网页 `cmpHint` 同文案）。 */
    const val HINT_INSUFFICIENT: String = "同期数据不足"

    private const val HOUR_MS = 3_600_000L

    private val HH_MM = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
    private val MM_DD_HH_MM = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)

    // ------------------------------------------------------------ 13/16 号楼隐藏 24h

    fun isSlowBuilding(building: String?): Boolean = PowerStats.isSlowBuilding(building)

    /** 该楼栋是否显示某区间（13/16 号楼隐藏 24h；其它档正常）。 */
    fun showRange(range: PowerRange, building: String?): Boolean =
        !(range == PowerRange.H24 && isSlowBuilding(building))

    /** 过滤可见区间（输入默认 [PowerRange.entries]；13/16 返回 [D7, D30]）。 */
    fun showRange(ranges: List<PowerRange> = PowerRange.entries, building: String?): List<PowerRange> =
        ranges.filter { showRange(it, building) }

    /** 选中了当前楼栋不可见的档 → 回落到 7 天（切宿舍时归位，不覆盖用户显式选择）。 */
    fun normRange(range: PowerRange, building: String?): PowerRange =
        if (showRange(range, building)) range else PowerRange.D7

    // ------------------------------------------------------------ 比较取数窗口

    /**
     * 比较取数来源（**与网页 `POWER.cmpSource` 同口径**）：
     *
     * - 24h → 已加载的 7d；
     * - 7d → 慢频房已加载的 30d，其余隐藏补拉 14d；
     * - 30d → 隐藏补拉 70d。
     *
     * @param slowRoom 当前宿舍是否为慢频房（13/16 号楼 && 24h 变化 <6 次，与 [PowerStats.isSlowRoom] 一致）
     */
    fun compareSource(range: PowerRange, slowRoom: Boolean): PowerCompareSource = when (range) {
        PowerRange.H24 -> PowerCompareSource(
            key = PowerRange.D7.key,
            windowMs = PowerRange.D7.windowMs,
            loadedRange = PowerRange.D7,
        )

        PowerRange.D7 -> if (slowRoom) {
            PowerCompareSource(
                key = PowerRange.D30.key,
                windowMs = PowerRange.D30.windowMs,
                loadedRange = PowerRange.D30,
            )
        } else {
            PowerCompareSource(
                key = PowerCompareRange.D14.key,
                windowMs = PowerCompareRange.D14.windowMs,
                hiddenRange = PowerCompareRange.D14,
            )
        }

        PowerRange.D30 -> PowerCompareSource(
            key = PowerCompareRange.D70.key,
            windowMs = PowerCompareRange.D70.windowMs,
            hiddenRange = PowerCompareRange.D70,
        )
    }

    // ------------------------------------------------------------ 自然周期窗口

    /**
     * 计算「当前周期」与「上一周期同期」两个窗口。
     *
     * 上一周期结束 = 当前时刻 - 1 个自然周期（日/周/月），因此两端均为「同一时刻」；
     * 上一周期开始 = 该日/该周/该月自然起点。
     */
    fun windows(
        range: PowerRange,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Pair<PowerCompareWindow, PowerCompareWindow> {
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val currentStart: ZonedDateTime
        val previousStart: ZonedDateTime
        val previousEnd: ZonedDateTime
        when (range) {
            PowerRange.H24 -> {
                previousEnd = now.minusDays(1)
                currentStart = now.toLocalDate().atStartOfDay(zone)
                previousStart = previousEnd.toLocalDate().atStartOfDay(zone)
            }

            PowerRange.D7 -> {
                previousEnd = now.minusWeeks(1)
                currentStart = now.toLocalDate().with(DayOfWeek.MONDAY).atStartOfDay(zone)
                previousStart = previousEnd.toLocalDate().with(DayOfWeek.MONDAY).atStartOfDay(zone)
            }

            PowerRange.D30 -> {
                // 上月同一日同时刻；若上月无该日（如 3-31→2 月），ZonedDateTime.minusMonths 会钳到月末
                previousEnd = now.minusMonths(1)
                currentStart = now.toLocalDate().withDayOfMonth(1).atStartOfDay(zone)
                previousStart = previousEnd.toLocalDate().withDayOfMonth(1).atStartOfDay(zone)
            }
        }
        val currentLabel = when (range) {
            PowerRange.H24 -> "今日"
            PowerRange.D7 -> "本周"
            PowerRange.D30 -> "本月"
        }
        val previousLabel = when (range) {
            PowerRange.H24 -> "昨日"
            PowerRange.D7 -> "上周"
            PowerRange.D30 -> "上月"
        }
        return PowerCompareWindow(
            label = currentLabel,
            start = currentStart.toInstant().toEpochMilli(),
            end = nowMillis,
        ) to PowerCompareWindow(
            label = previousLabel,
            start = previousStart.toInstant().toEpochMilli(),
            end = previousEnd.toInstant().toEpochMilli(),
        )
    }

    /** 各档最短窗口（窗口太短不硬比）：24h ≥ 2h、7d ≥ 12h、30d ≥ 48h。 */
    fun minSpanMs(range: PowerRange): Long = when (range) {
        PowerRange.H24 -> 2 * HOUR_MS
        PowerRange.D7 -> 12 * HOUR_MS
        PowerRange.D30 -> 48 * HOUR_MS
    }

    /**
     * 采样断档容忍（网页 `POWER.cmpGapTol` 同口径）：`max(1h, 3 × 中位采样间隔)`。
     *
     * 中位数取该档**整个取数窗口**：24h 档传 7d 源数据；7d 档传 14d/30d；30d 档传 70d。
     * 慢频房（日更）中位间隔约 24h → gapTol ≈ 72h；实时房 30min → 1.5h。
     */
    fun gapTol(source: List<PowerPoint>): Long {
        val sorted = source.filter { it.q.isFinite() }.sortedBy { it.t }
        if (sorted.size < 2) return GAP_TOL_MIN_MS
        val gaps = ArrayList<Long>(sorted.size - 1)
        for (index in 1 until sorted.size) {
            val gap = sorted[index].t - sorted[index - 1].t
            if (gap > 0) gaps.add(gap)
        }
        if (gaps.isEmpty()) return GAP_TOL_MIN_MS
        gaps.sort()
        // 与网页 `POWER.cmpGapTol` 一致：偶数个间隔取上中位（gaps[floor(n/2)]）。
        val median = gaps[gaps.size / 2]
        return maxOf(GAP_TOL_MIN_MS, 3 * median)
    }

    /**
     * 窗口有效性（网页 `POWER.cmpWindowOk` 同口径，替代旧「窗口内首末跨度 ≥35%」判定）：
     * 窗口时长 ≥ 档位下限、窗口内 ≥2 个采样、首点贴窗口起点、末点贴窗口终点、
     * 窗口内相邻采样间隔均 ≤ [gapTol]。
     *
     * [points] 必须是 [pointsIn] 的结果（时间升序且已落在窗口 [start,end] 内）。
     */
    fun windowOk(
        points: List<PowerPoint>,
        window: PowerCompareWindow,
        range: PowerRange,
        source: List<PowerPoint>,
    ): Boolean {
        if (points.size < 2) return false
        if (window.durationMillis < minSpanMs(range)) return false
        val tol = gapTol(source)
        if (points.first().t - window.start > tol) return false
        if (window.end - points.last().t > tol) return false
        for (index in 1 until points.size) {
            if (points[index].t - points[index - 1].t > tol) return false
        }
        return true
    }

    /** 窗口内真实采样跨度比例（仅写入结果字段留档，**不再**用于有效性判定；样本 <2 → 0）。 */
    private fun spanCoverage(points: List<PowerPoint>, window: PowerCompareWindow): Double {
        if (points.size < 2) return 0.0
        val span = (points.last().t - points.first().t).toDouble()
        val duration = window.durationMillis.toDouble()
        if (duration <= 0.0) return 0.0
        return (span / duration).coerceIn(0.0, 1.0)
    }

    /**
     * 窗口内用电量 = 相邻真实采样下降之和（不插值；上升视为充值/异常跳过；
     * `> max(5, 4×中位数)` 的异常扣减（水费从电费账户扣等）不计入，与网页 `deriveRange` 同口径）。
     * 结果保留 2 位小数（网页 `d.drop` 同口径）。样本不足 2 或窗口时长为 0 → null。
     */
    fun usageIn(points: List<PowerPoint>, window: PowerCompareWindow): Double? {
        val inside = pointsIn(points, window)
        if (inside.size < 2) return null
        val deduct = PowerStats.deductOf(inside)
        var used = 0.0
        for (index in 1 until inside.size) {
            val drop = inside[index - 1].q - inside[index].q
            // 正常下降计入；充值上升（drop<0）/噪声（≤MIN_DELTA）/异常扣减（>deduct.thr）都跳过。
            if (drop > MIN_DELTA && drop <= deduct.thr) used += drop
        }
        // 与网页 deriveRange 的 d.drop 一致：2 位小数（比较百分比也基于同一数值）。
        return PowerStats.round2(used)
    }

    /**
     * 窗口内真实采样点（按时间升序；窗口闭区间 `[start,end]`，与网页 `cmpWindowPts` 一致）。
     */
    fun pointsIn(points: List<PowerPoint>, window: PowerCompareWindow): List<PowerPoint> =
        points.asSequence()
            .filter { it.q.isFinite() && it.t >= window.start && it.t <= window.end }
            .sortedBy { it.t }
            .toList()

    // ------------------------------------------------------------ 比较

    /**
     * 计算某档的自然周期同期比较；不可比较时返回 `available=false` + 中文 [PowerCompareResult.reason]。
     *
     * 有效性按五端 v2 规格：先看两侧窗口是否成立（最短窗口/采样点/首末点贴合/断档），
     * 再看用电下限（本期 ≥0.05、上一周期 ≥0.10 度）。旧 35% 跨度判定不再参与。
     */
    fun compare(
        range: PowerRange,
        history: List<PowerPoint>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): PowerCompareResult {
        val (currentWindow, previousWindow) = windows(range, nowMillis, zone)
        val currentPoints = pointsIn(history, currentWindow)
        val previousPoints = pointsIn(history, previousWindow)
        val currentCoverage = spanCoverage(currentPoints, currentWindow)
        val previousCoverage = spanCoverage(previousPoints, previousWindow)
        val currentUse = usageIn(currentPoints, currentWindow)
        val previousUse = usageIn(previousPoints, previousWindow)
        val currentOk = windowOk(currentPoints, currentWindow, range, history)
        val previousOk = windowOk(previousPoints, previousWindow, range, history)
        val label = when (range) {
            PowerRange.H24 -> "较昨日同期"
            PowerRange.D7 -> "较上周同期"
            PowerRange.D30 -> "较上月同期"
        }
        val title = windowTitle(currentWindow, previousWindow, zone)
        // 徽标自带基准（今日/本周/本月已用度数），避免与 tile 的滚动窗口数值混读。
        val basisText = currentUse?.let { "${currentWindow.label} ${PowerStats.fmtQ(it)} 度" }
        val unavailable = { reason: String ->
            PowerCompareResult(
                range = range,
                available = false,
                label = label,
                currentUse = currentUse,
                previousUse = previousUse,
                currentWindow = currentWindow,
                previousWindow = previousWindow,
                currentCoverage = currentCoverage,
                previousCoverage = previousCoverage,
                reason = reason,
                title = title,
                basisText = basisText,
            )
        }
        if (currentUse == null || !currentOk) {
            return unavailable("数据积累中")
        }
        if (currentUse < MIN_CURRENT_USAGE) {
            return unavailable("当前周期无有效用电数据")
        }
        if (previousUse == null || !previousOk) {
            return unavailable("上一周期数据不足")
        }
        if (previousUse < MIN_PREVIOUS_USAGE) {
            return unavailable("上一周期无有效用电数据")
        }
        val percent = (currentUse - previousUse) / previousUse * 100.0
        if (!percent.isFinite()) return unavailable("数据异常")
        return PowerCompareResult(
            range = range,
            available = true,
            label = label,
            percent = percent,
            currentUse = currentUse,
            previousUse = previousUse,
            currentWindow = currentWindow,
            previousWindow = previousWindow,
            currentCoverage = currentCoverage,
            previousCoverage = previousCoverage,
            title = title,
            basisText = basisText,
        )
    }

    /**
     * 徽标整行文案：`今日 2.98 度 · 较昨日同期 +7.0%`（安卓百分比保留 1 位小数）。
     * 不可比较（或缺少百分比/基准）时返回 null。
     */
    fun comparisonText(result: PowerCompareResult): String? {
        if (!result.available) return null
        val percent = result.percent ?: return null
        val basis = result.basisText ?: return null
        return "$basis · ${result.label} ${formatPercent(percent)}"
    }

    /** 三档一次算完（UI 切档用；结果只依赖 history/now）。 */
    fun compareAll(
        history: List<PowerPoint>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Map<PowerRange, PowerCompareResult> = PowerRange.entries.associateWith { range ->
        compare(range, history, nowMillis, zone)
    }

    /** `+12.3%` / `-4.5%` / `0%`（1 位小数；正数带 +，负数自带 -）。 */
    fun formatPercent(value: Double): String {
        if (!value.isFinite()) return "0%"
        val rounded = String.format(Locale.CHINA, "%.1f", value)
        val prefix = if (value > 0.05) "+" else ""
        return "$prefix$rounded%"
    }

    /** 比较标题：`今日 00:00–21:00 vs 昨日 00:00–21:00`。 */
    fun windowTitle(
        current: PowerCompareWindow,
        previous: PowerCompareWindow,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val currentText = windowText(current, zone)
        val previousText = windowText(previous, zone)
        return "$currentText vs $previousText"
    }

    /** 单窗口时间文案：`今日 00:00–21:00`（跨日时带上月日）。 */
    fun windowText(window: PowerCompareWindow, zone: ZoneId = ZoneId.systemDefault()): String {
        val start = Instant.ofEpochMilli(window.start).atZone(zone)
        val end = Instant.ofEpochMilli(window.end).atZone(zone)
        val sameDay = start.toLocalDate() == end.toLocalDate()
        val startText = if (sameDay) {
            HH_MM.format(start)
        } else {
            MM_DD_HH_MM.format(start)
        }
        val endText = if (sameDay) {
            HH_MM.format(end)
        } else {
            MM_DD_HH_MM.format(end)
        }
        return "${window.label} $startText–$endText"
    }

    /** 不可比较时 UI 可展示的中文原因（页面弱提示固定用 [HINT_INSUFFICIENT]）。 */
    fun unavailableHint(result: PowerCompareResult): String = result.reason.orEmpty()
}
