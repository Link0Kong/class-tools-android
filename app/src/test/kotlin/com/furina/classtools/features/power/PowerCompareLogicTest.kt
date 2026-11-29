package com.furina.classtools.features.power

import com.furina.classtools.data.power.PowerCompareRange
import com.furina.classtools.data.power.PowerPoint
import com.furina.classtools.data.power.PowerRange
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerCompareLogicTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now: Long = LocalDateTime.of(2026, 11, 11, 21, 0).atZone(zone).toInstant().toEpochMilli()

    private fun at(month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(2026, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    /** 从 start 起每小时一个采样，q 线性下降（dropPerHour）。 */
    private fun decliningSeries(start: Long, hours: Int, dropPerHour: Double, startQ: Double = 100.0): List<PowerPoint> =
        (0..hours).map { h -> PowerPoint(q = startQ - dropPerHour * h, t = start + h * 3_600_000L) }

    /** 从 start 到 end（含端点）每 stepMs 一个采样，q 按 rate 线性下降。 */
    private fun seriesUntil(
        start: Long,
        end: Long,
        stepMs: Long,
        rate: Double,
        startQ: Double = 2000.0,
    ): List<PowerPoint> {
        val out = ArrayList<PowerPoint>()
        var t = start
        var q = startQ
        while (t <= end) {
            out.add(PowerPoint(q = q, t = t))
            q -= rate
            t += stepMs
        }
        return out
    }

    // ------------------------------------------------------------ 自然周期窗口

    @Test
    fun `24h 窗口今日 0 点到现在 vs 昨日同时刻`() {
        val (current, previous) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        assertEquals(at(11, 11, 0, 0), current.start)
        assertEquals(now, current.end)
        assertEquals(at(11, 10, 0, 0), previous.start)
        assertEquals(at(11, 10, 21, 0), previous.end)
        assertEquals("今日", current.label)
        assertEquals("昨日", previous.label)
    }

    @Test
    fun `7d 窗口本周一 vs 上周一同一时刻`() {
        val (current, previous) = PowerCompareLogic.windows(PowerRange.D7, now, zone)
        assertEquals(at(11, 9, 0, 0), current.start) // 2026-11-09 周一
        assertEquals(at(11, 2, 0, 0), previous.start)
        assertEquals(at(11, 4, 21, 0), previous.end)
        assertEquals("本周", current.label)
        assertEquals("上周", previous.label)
    }

    @Test
    fun `30d 窗口本月 1 日 vs 上月 1 日同一日同时刻`() {
        val (current, previous) = PowerCompareLogic.windows(PowerRange.D30, now, zone)
        assertEquals(at(11, 1, 0, 0), current.start)
        assertEquals(at(10, 1, 0, 0), previous.start)
        assertEquals(at(10, 11, 21, 0), previous.end)
        assertEquals("本月", current.label)
        assertEquals("上月", previous.label)
    }

    // ------------------------------------------------------------ 断档容忍 / 窗口有效性（v2）

    @Test
    fun `断档容忍为三倍中位采样间隔且不低于 1 小时`() {
        val start = at(11, 11, 0, 0)
        // 30 分钟采样 → 3 × 30min = 1.5h
        val halfHour = seriesUntil(start, start + 6 * 3_600_000L, 1_800_000L, rate = 0.1)
        assertEquals(5_400_000L, PowerCompareLogic.gapTol(halfHour))
        // 采样间隔小于 1h → 取下限 1h
        val sparse = listOf(PowerPoint(10.0, start), PowerPoint(9.0, start + 10 * 60_000L))
        assertEquals(3_600_000L, PowerCompareLogic.gapTol(sparse))
        // 空/单点 → 1h
        assertEquals(3_600_000L, PowerCompareLogic.gapTol(emptyList()))
        // 慢频房日更（中位 24h）→ 72h（日更点不误判断采）
        val daily = seriesUntil(start, start + 5 * 24 * 3_600_000L, 24 * 3_600_000L, rate = 1.0)
        assertEquals(72 * 3_600_000L, PowerCompareLogic.gapTol(daily))
    }

    @Test
    fun `窗口有效性看最短窗口 首末点贴合与中间断档`() {
        val (current, _) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        // 30 分钟采样、首末点分别落在窗口起终点 → 有效
        val full = seriesUntil(current.start, current.end, 1_800_000L, rate = 0.5)
        assertTrue(PowerCompareLogic.windowOk(full, current, PowerRange.H24, full))
        // 今日 12:00 才开始（首点离起点 12h > 1.5h）→ 无效
        val late = seriesUntil(current.start + 12 * 3_600_000L, current.end, 1_800_000L, rate = 0.5)
        assertFalse(PowerCompareLogic.windowOk(late, current, PowerRange.H24, full))
        // 中间断档 3h（> 1.5h）→ 无效
        val gap = full.filter { it.t < current.start + 6 * 3_600_000L || it.t > current.start + 8 * 3_600_000L }
        assertFalse(PowerCompareLogic.windowOk(PowerCompareLogic.pointsIn(gap, current), current, PowerRange.H24, gap))
        // 末点早停 3h（> 1.5h）→ 无效
        val earlyEnd = full.filter { it.t <= current.end - 3 * 3_600_000L }
        assertFalse(
            PowerCompareLogic.windowOk(
                PowerCompareLogic.pointsIn(earlyEnd, current),
                current,
                PowerRange.H24,
                earlyEnd,
            ),
        )
    }

    // ------------------------------------------------------------ 用电

    @Test
    fun `用电量为窗口内真实下降和 不插值 忽略上升`() {
        val (current, _) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        val points = listOf(
            PowerPoint(100.0, current.start + 3_600_000L), // 01:00
            PowerPoint(98.5, current.start + 2 * 3_600_000L), // -1.5
            PowerPoint(99.0, current.start + 3 * 3_600_000L), // 充值上升忽略
            PowerPoint(97.0, current.start + 4 * 3_600_000L), // -2.0
            PowerPoint(96.998, current.start + 5 * 3_600_000L), // 噪声 <0.005 忽略
        )
        val usage = PowerCompareLogic.usageIn(points, current)
        assertEquals(3.5, usage!!, 0.0001)
        assertNull(PowerCompareLogic.usageIn(listOf(PowerPoint(1.0, current.start)), current))
    }

    // ------------------------------------------------------------ 比较

    @Test
    fun `今日与昨日同期比较百分比`() {
        val (current, previous) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        // 窗口取闭区间 [start,end]（与网页 cmpWindowPts 同口径）→ 末点不要落在 end 上，避免多算一次下降。
        val history = decliningSeries(current.start, 20, dropPerHour = 1.0) +
            decliningSeries(previous.start, 20, dropPerHour = 0.8, startQ = 90.0)
        val result = PowerCompareLogic.compare(PowerRange.H24, history, now, zone)
        assertTrue(result.available)
        assertEquals("较昨日同期", result.label)
        assertEquals(20.0, result.currentUse!!, 0.0001)
        assertEquals(16.0, result.previousUse!!, 0.0001)
        assertEquals((20.0 - 16.0) / 16.0 * 100.0, result.percent!!, 0.0001)
        assertTrue(result.badgeText!!.startsWith("+"))
        assertEquals("+25.0%", result.badgeText)
        assertTrue(result.title.contains("今日"))
        assertTrue(result.title.contains("昨日"))
    }

    @Test
    fun `比较行文案包含今日用电与较昨日同期百分比`() {
        val (current, previous) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        val history = decliningSeries(current.start, 20, dropPerHour = 1.0) +
            decliningSeries(previous.start, 20, dropPerHour = 0.8, startQ = 90.0)
        val result = PowerCompareLogic.compare(PowerRange.H24, history, now, zone)
        val text = PowerCompareLogic.comparisonText(result)!!
        assertEquals("今日 20.00 度 · 较昨日同期 +25.0%", text)
        assertTrue(text.contains("今日 20.00 度 · 较昨日同期 +"))
        assertTrue(text.endsWith("%"))
    }

    @Test
    fun `当前覆盖不足时不可比较 数据积累中`() {
        val history = listOf(
            PowerPoint(100.0, now - 3_600_000L),
            PowerPoint(99.0, now - 1_800_000L),
        )
        val result = PowerCompareLogic.compare(PowerRange.H24, history, now, zone)
        assertFalse(result.available)
        assertEquals("数据积累中", result.reason)
        assertNull(result.badgeText)
        assertNull(PowerCompareLogic.comparisonText(result))
    }

    @Test
    fun `今日断采 12 小时后 24h 档不可比`() {
        val (_, previous) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        // 昨日采样完整；今日 12:00 前无采样 → 首点离窗口起点 12h（> gapTol 1.5h）
        val history = seriesUntil(previous.start, previous.end, 1_800_000L, rate = 0.02) +
            seriesUntil(at(11, 11, 12, 0), now, 1_800_000L, rate = 0.02, startQ = 60.0)
        val result = PowerCompareLogic.compare(PowerRange.H24, history, now, zone)
        assertFalse(result.available)
        assertEquals("数据积累中", result.reason)
        assertNull(result.percent)
    }

    @Test
    fun `00 30 的 24h 窗口太短不可比`() {
        val earlyNow = LocalDateTime.of(2026, 11, 11, 0, 30).atZone(zone).toInstant().toEpochMilli()
        val (current, previous) = PowerCompareLogic.windows(PowerRange.H24, earlyNow, zone)
        val history = seriesUntil(current.start, current.end, 600_000L, rate = 0.01) +
            seriesUntil(previous.start, previous.end, 600_000L, rate = 0.01)
        val result = PowerCompareLogic.compare(PowerRange.H24, history, earlyNow, zone)
        assertFalse(result.available)
        // 窗口仅 30 分钟（<24h 档 2h 下限）→ 即使采样贴合也不硬比
        assertEquals("数据积累中", result.reason)
    }

    @Test
    fun `上一周期覆盖不足时不硬凑`() {
        val (current, _) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        // 只有今天数据（昨天无采样）
        val history = decliningSeries(current.start, 20, dropPerHour = 1.0)
        val result = PowerCompareLogic.compare(PowerRange.H24, history, now, zone)
        assertFalse(result.available)
        assertEquals("上一周期数据不足", result.reason)
        assertEquals(0.0, result.previousCoverage, 0.0)
    }

    @Test
    fun `上一周期无有效下降时不可比较`() {
        val (current, previous) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        // 昨天全是上升/充电（无下降）
        val history = decliningSeries(current.start, 20, dropPerHour = 1.0) +
            (0..20).map { h -> PowerPoint(50.0 + h, previous.start + h * 3_600_000L) }
        val result = PowerCompareLogic.compare(PowerRange.H24, history, now, zone)
        assertFalse(result.available)
        assertEquals("上一周期无有效用电数据", result.reason)
    }

    @Test
    fun `上一周期用电低于 0 10 度时不可比较`() {
        val (current, previous) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        // 昨日 11h 只下降 0.08 度（>旧 0.01 门槛，但 < v2 的 0.10 度下限）；今日正常
        val prev = ArrayList<PowerPoint>()
        var q = 90.0
        for (h in 0..20) {
            prev.add(PowerPoint(q, previous.start + h * 3_600_000L))
            if (h < 10) q -= 0.008
        }
        val history = decliningSeries(current.start, 20, dropPerHour = 1.0) + prev
        val result = PowerCompareLogic.compare(PowerRange.H24, history, now, zone)
        assertFalse(result.available)
        assertEquals(0.08, result.previousUse!!, 0.0001)
        assertEquals("上一周期无有效用电数据", result.reason)
    }

    @Test
    fun `7d 与 30d 历史不足时自动隐藏`() {
        val (current, _) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        val history = decliningSeries(current.start, 20, dropPerHour = 1.0)
        assertFalse(PowerCompareLogic.compare(PowerRange.D7, history, now, zone).available)
        assertFalse(PowerCompareLogic.compare(PowerRange.D30, history, now, zone).available)
        val all = PowerCompareLogic.compareAll(history, now, zone)
        assertEquals(3, all.size)
        assertTrue(all.containsKey(PowerRange.H24))
    }

    @Test
    fun `只有 30 天历史时 30d 档不可比`() {
        // 云端只保留 30 天：上月同期整段缺失 → 不拿残缺周期硬算
        val history = seriesUntil(now - 30L * 24 * 3_600_000L, now, 1_800_000L, rate = 0.02)
        val result = PowerCompareLogic.compare(PowerRange.D30, history, now, zone)
        assertFalse(result.available)
        assertEquals("上一周期数据不足", result.reason)
        assertNull(result.percent)
        assertNull(PowerCompareLogic.comparisonText(result))
    }

    @Test
    fun `75 天历史时 30d 档可比`() {
        val (current, _) = PowerCompareLogic.windows(PowerRange.D30, now, zone)
        // 30 分钟采样、75 天；11-01 前 -0.01 度/段，本月 -0.02 度/段：
        // 本月 10.44 度、上月同期 5.22 度 → +100.0%（与仓库 70d 分片取数的独立重算一致）。
        val points = ArrayList<PowerPoint>()
        var t = now - 75L * 24 * 3_600_000L
        var q = 2000.0
        while (t <= now) {
            points.add(PowerPoint(q = q, t = t))
            q -= if (t < current.start) 0.01 else 0.02
            t += 1_800_000L
        }
        val result = PowerCompareLogic.compare(PowerRange.D30, points, now, zone)
        assertTrue(result.available)
        assertEquals(10.44, result.currentUse!!, 0.001)
        assertEquals(5.22, result.previousUse!!, 0.001)
        assertEquals(100.0, result.percent!!, 0.001)
        assertEquals("本月 10.44 度", result.basisText)
        assertEquals("本月 10.44 度 · 较上月同期 +100.0%", PowerCompareLogic.comparisonText(result))
    }

    @Test
    fun `慢频房日更采样仍能显示 7d 比较`() {
        // 13/16 号楼日更：中位间隔 24h → gapTol 72h，7 天档不因采样稀疏被误判
        val daily = seriesUntil(at(10, 12, 0, 0), at(11, 11, 0, 0), 24 * 3_600_000L, rate = 1.0)
        val result = PowerCompareLogic.compare(PowerRange.D7, daily, now, zone)
        assertTrue(result.available)
        assertEquals(2.0, result.currentUse!!, 0.0001)
        assertEquals(2.0, result.previousUse!!, 0.0001)
        assertEquals(0.0, result.percent!!, 0.0001)
        assertEquals("本周 2.00 度 · 较上周同期 0.0%", PowerCompareLogic.comparisonText(result))
    }

    // ------------------------------------------------------------ 比较取数窗口（web cmpSource）

    @Test
    fun `对比取数窗口与网页 cmpSource 同口径`() {
        val h24 = PowerCompareLogic.compareSource(PowerRange.H24, slowRoom = false)
        assertEquals("7d", h24.key)
        assertEquals(PowerRange.D7, h24.loadedRange)
        assertNull(h24.hiddenRange)

        val d7 = PowerCompareLogic.compareSource(PowerRange.D7, slowRoom = false)
        assertEquals("14d", d7.key)
        assertEquals(PowerCompareRange.D14, d7.hiddenRange)
        assertNull(d7.loadedRange)
        assertEquals(14L * 24 * 3600 * 1000, d7.windowMs)

        // 慢频房（13/16 日更）7 天比较用已加载的 30d，与网页 isSlowRoom 分支一致
        val d7Slow = PowerCompareLogic.compareSource(PowerRange.D7, slowRoom = true)
        assertEquals("30d", d7Slow.key)
        assertEquals(PowerRange.D30, d7Slow.loadedRange)
        assertNull(d7Slow.hiddenRange)

        val d30 = PowerCompareLogic.compareSource(PowerRange.D30, slowRoom = false)
        assertEquals("70d", d30.key)
        assertEquals(PowerCompareRange.D70, d30.hiddenRange)
        assertEquals(70L * 24 * 3600 * 1000, d30.windowMs)
    }

    @Test
    fun `异常扣减不计入比较用电量`() {
        val (current, _) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        val points = listOf(
            PowerPoint(100.0, current.start + 3_600_000L),
            PowerPoint(99.5, current.start + 2 * 3_600_000L), // -0.5 正常
            PowerPoint(99.0, current.start + 3 * 3_600_000L), // -0.5 正常
            PowerPoint(60.0, current.start + 4 * 3_600_000L), // -39 异常扣减（水费）
            PowerPoint(59.5, current.start + 5 * 3_600_000L), // -0.5 正常
        )
        // 只算 3 次 -0.5；异常大跌不计（与网页 deriveRange 同口径）
        assertEquals(1.5, PowerCompareLogic.usageIn(points, current)!!, 0.0001)
    }

    @Test
    fun `当前周期用电过小时不可比较`() {
        val (current, previous) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        // 今日覆盖足够、只有 4 次 0.01 度下降（合计 0.04：>旧 0.01 门槛，< v2 的 0.05 度下限）
        val flat = ArrayList<PowerPoint>()
        var q = 50.0
        for (h in 0..20) {
            flat.add(PowerPoint(q, current.start + h * 3_600_000L))
            if (h < 4) q -= 0.01
        }
        val prev = decliningSeries(previous.start, 21, dropPerHour = 1.0, startQ = 90.0)
        val result = PowerCompareLogic.compare(PowerRange.H24, flat + prev, now, zone)
        assertFalse(result.available)
        assertEquals(0.04, result.currentUse!!, 0.0001)
        assertEquals("当前周期无有效用电数据", result.reason)
        assertNull(result.badgeText)
    }

    // ------------------------------------------------------------ 13/16 隐藏 24h

    @Test
    fun `13 与 16 号楼隐藏 24h 其它楼栋显示`() {
        assertTrue(PowerCompareLogic.isSlowBuilding("13号楼"))
        assertTrue(PowerCompareLogic.isSlowBuilding("16号楼"))
        assertFalse(PowerCompareLogic.isSlowBuilding("23号楼A座"))
        assertFalse(PowerCompareLogic.isSlowBuilding(null))
        assertFalse(PowerCompareLogic.showRange(PowerRange.H24, "13号楼"))
        assertFalse(PowerCompareLogic.showRange(PowerRange.H24, "16号楼"))
        assertTrue(PowerCompareLogic.showRange(PowerRange.H24, "23号楼B座"))
        assertTrue(PowerCompareLogic.showRange(PowerRange.D7, "13号楼"))
        assertTrue(PowerCompareLogic.showRange(PowerRange.D30, "16号楼"))
    }

    @Test
    fun `可见区间与默认档回退`() {
        assertEquals(
            listOf(PowerRange.D7, PowerRange.D30),
            PowerCompareLogic.showRange(building = "13号楼"),
        )
        assertEquals(
            listOf(PowerRange.H24, PowerRange.D7, PowerRange.D30),
            PowerCompareLogic.showRange(building = "23号楼A座"),
        )
        assertEquals(PowerRange.D7, PowerCompareLogic.normRange(PowerRange.H24, "13号楼"))
        assertEquals(PowerRange.H24, PowerCompareLogic.normRange(PowerRange.H24, "23号楼A座"))
        assertEquals(PowerRange.D30, PowerCompareLogic.normRange(PowerRange.D30, "16号楼"))
    }

    // ------------------------------------------------------------ 文案 / 常量

    @Test
    fun `百分比文案与窗口标题`() {
        assertEquals("+12.3%", PowerCompareLogic.formatPercent(12.34))
        assertEquals("-4.5%", PowerCompareLogic.formatPercent(-4.5))
        assertEquals("0%", PowerCompareLogic.formatPercent(Double.NaN))
        val (current, previous) = PowerCompareLogic.windows(PowerRange.H24, now, zone)
        val title = PowerCompareLogic.windowTitle(current, previous, zone)
        assertTrue(title.contains("今日 00:00–21:00"))
        assertTrue(title.contains("昨日 00:00–21:00"))
        assertEquals(0.005, PowerCompareLogic.MIN_DELTA, 0.0)
        assertEquals(0.05, PowerCompareLogic.MIN_CURRENT_USAGE, 0.0)
        assertEquals(0.10, PowerCompareLogic.MIN_PREVIOUS_USAGE, 0.0)
        assertEquals(2 * 3_600_000L, PowerCompareLogic.minSpanMs(PowerRange.H24))
        assertEquals(12 * 3_600_000L, PowerCompareLogic.minSpanMs(PowerRange.D7))
        assertEquals(48 * 3_600_000L, PowerCompareLogic.minSpanMs(PowerRange.D30))
        assertEquals("同期数据不足", PowerCompareLogic.HINT_INSUFFICIENT)
    }
}
