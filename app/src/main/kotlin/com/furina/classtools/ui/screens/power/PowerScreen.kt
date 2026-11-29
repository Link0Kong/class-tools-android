@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.furina.classtools.ui.screens.power

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Refresh
import com.furina.classtools.ui.components.light.CtLightAlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.furina.classtools.data.power.PowerDirectoryRepository
import com.furina.classtools.data.power.PowerDirectoryResult
import com.furina.classtools.data.power.PowerHistoryResult
import com.furina.classtools.data.power.PowerHistoryWindowResult
import com.furina.classtools.data.power.PowerPoint
import com.furina.classtools.data.power.PowerRange
import com.furina.classtools.data.power.PowerRepository
import com.furina.classtools.data.power.PowerRooms
import com.furina.classtools.data.power.PowerRow
import com.furina.classtools.data.power.PowerRowResult
import com.furina.classtools.data.power.PowerState
import com.furina.classtools.data.power.PowerStats
import com.furina.classtools.data.power.PowerTile
import com.furina.classtools.data.power.RoomInfo
import com.furina.classtools.data.session.Session
import com.furina.classtools.data.sync.UserDataRepository
import com.furina.classtools.features.power.PowerCompareLogic
import com.furina.classtools.features.power.PowerCompareResult
import com.furina.classtools.ui.components.CtLoading
import com.furina.classtools.ui.components.CtPill
import com.furina.classtools.ui.components.ctTopBarRaw
import com.furina.classtools.ui.components.ExpressiveBackground
import com.furina.classtools.ui.components.expressive.CtBottomSheet
import com.furina.classtools.ui.components.expressive.CtBottomSheetFooter
import com.furina.classtools.ui.components.expressive.CtBottomSheetHeader
import com.furina.classtools.ui.components.expressive.CtChipGroup
import com.furina.classtools.ui.components.expressive.CtChipOption
import com.furina.classtools.ui.components.tool.CtToolCard
import com.furina.classtools.ui.components.tool.CtToolField
import com.furina.classtools.ui.components.tool.CtToolPrimaryButton
import com.furina.classtools.ui.components.tool.CtToolSegmented
import com.furina.classtools.ui.theme.CtRadius
import com.furina.classtools.ui.theme.CtSpace
import com.furina.classtools.ui.theme.CtTokens
import com.furina.classtools.ui.theme.ctEmphasized
import com.furina.classtools.ui.theme.rememberReduceMotion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 「区间用电」tile 的 key（[PowerStats.tilesOf]；对应网页 `#pwUseTile`）。 */
private const val TILE_KEY_USE = "use"

/**
 * 宿舍电费页（hero 电量 + 24h/7d/30d 趋势 + 指标 tile；口径与网页/小程序一致）。
 *
 * 接线方式（由 Lead 在 MainNavHost 完成）：
 * ```kotlin
 * "power" -> PowerScreen(
 *     onBack = { navController.popBackStack() },
 *     repository = container.powerRepository,
 *     userDataRepository = container.userDataRepository,
 *     session = session,
 * )
 * ```
 *
 * 关键行为（web/AGENTS.md §4b-8/11/16/17 + web/CHANGELOG.md 增量 53）：
 * - 未选择宿舍 → **0 请求**；选择写入 userdata v6 `power` section（`sel/at/low`）；
 * - 趋势：点击/左右拖动命中最近真实采样点 → 竖线 + 圆点 + **右上角固定气泡**（绘图区外）；
 *   **禁止横向滚动**；空态不画图；
 * - 同期比较：「区间用电」tile 内**独立一行**（`今日 2.98 度 · 较昨日同期 +7.0%`；不可比时弱提示
 *   「同期数据不足」，加载中不提示）；自然周期同期窗口、采样有效性守卫（最短窗口/首末点/断档/用电下限）、
 *   14d/70d 隐藏窗口补拉（70d 按 30 天分片）与网页 `POWER.cmpSource` 同口径；
 * - 充值后趋势可读：区间内 `Δq>0.5` 的充值跳变 → 绘图值扣除累计充值（连续下降）、充值竖虚线、
 *   标题「· 已折算充值」、图例「充值 +N 度（已折算）」；y 轴按折算范围，**真实剩余**仍在图例/游标；
 * - 慢频房（13/16 号楼）：固定「日更」标记；30d 真实变化点 slowStats；估算「参考」；
 * - 上次充值：跨区间口径——始终取 30d（云端保留的全部历史）最近一次电量上升，值显示**充值量** `+Δq` 度
 *   （不是充值后余额），切 24h/7d/30d 不丢失；
 * - 慢更新：24h 变化 ≤2 次 → 「数据更新较慢 · 上次变化 …」/「数据未更新」；
 * - 隐私：仅展示楼栋+房间号；不显示姓名/学号；不导出、不分享。
 *
 * @param initialSelectedRv 预览注入：初始关注宿舍
 * @param initialRow 预览注入：电量行
 * @param initialHistories 预览注入：各区间采样
 * @param initialRooms 预览注入：宿舍目录（真实运行时由 [directoryRepository] 从云端读取）
 * @param skipLoad 预览/测试：跳过仓库请求
 * @param initialError 预览注入：错误态
 */
@Composable
fun PowerScreen(
    onBack: () -> Unit,
    repository: PowerRepository,
    modifier: Modifier = Modifier,
    userDataRepository: UserDataRepository? = null,
    directoryRepository: PowerDirectoryRepository? = null,
    session: Session? = null,
    clock: () -> Long = System::currentTimeMillis,
    initialSelectedRv: String? = null,
    initialLow: Int? = null,
    initialRow: PowerRow? = null,
    initialHistories: Map<PowerRange, List<PowerPoint>> = emptyMap(),
    initialRooms: List<RoomInfo> = emptyList(),
    initialRange: PowerRange = PowerRange.H24,
    initialSlowRoom: Boolean = false,
    skipLoad: Boolean = false,
    initialError: String? = null,
    /** 从工作台「未关注宿舍」卡进入时为 true：首帧直接弹出选择器（H-04）。 */
    initialPickerOpen: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val reduceMotion = rememberReduceMotion()
    val sectionsFlow: kotlinx.coroutines.flow.StateFlow<JsonObject> =
        userDataRepository?.currentSections ?: remember { MutableStateFlow(JsonObject(emptyMap())) }
    val sections by sectionsFlow.collectAsState()
    val udPower = remember(sections) { sections["power"] as? JsonObject }
    val udSel = remember(udPower) { PowerRooms.normalizeSel(udPower?.get("sel").asPlainString()) }
    val udLow = remember(udPower) { (udPower?.get("low") as? JsonPrimitive)?.content?.toIntOrNull() }

    var sel by remember { mutableStateOf(PowerRooms.normalizeSel(initialSelectedRv)) }
    var low by remember { mutableStateOf(PowerStats.normLow(initialLow)) }
    LaunchedEffect(udSel) { if (udSel.isNotEmpty()) sel = PowerRooms.normalizeSel(udSel) }
    LaunchedEffect(udLow) { if (udLow != null) low = PowerStats.normLow(udLow) }

    var phase by remember(skipLoad, initialError) {
        mutableStateOf(
            when {
                initialError != null -> PowerPhase.ERROR
                PowerRooms.normalizeSel(initialSelectedRv).isBlank() -> PowerPhase.IDLE
                skipLoad -> PowerPhase.READY
                else -> PowerPhase.LOADING
            },
        )
    }
    var row by remember(initialRow) { mutableStateOf(initialRow) }
    var histories by remember { mutableStateOf(initialHistories.toMap()) }
    // 同期比较的隐藏取数窗口（14d/70d；与网页 cmpSource 同口径，不进区间按钮）
    var compareExtraHistories by remember { mutableStateOf<Map<String, List<PowerPoint>>>(emptyMap()) }
    // 比较补拉状态：加载中不显示「同期数据不足」（避免闪烁）；取数完成（成功或失败）后才允许提示。
    var compareLoading by remember { mutableStateOf(false) }
    var compareFetchedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 主数据（当前值 + 当前档历史）已加载完成到哪一档：比较补拉等它完成后再发起，不抢首屏/切档请求。
    var loadedRange by remember { mutableStateOf<PowerRange?>(null) }
    val initialBuilding = remember { PowerRooms.buildingOf(PowerRooms.normalizeSel(initialSelectedRv)) }
    var range by remember { mutableStateOf(PowerCompareLogic.normRange(initialRange, initialBuilding)) }
    var rangeBeforeHidden by remember { mutableStateOf<PowerRange?>(null) }
    var showCompareDetail by remember { mutableStateOf(false) }
    var refreshToken by remember { mutableIntStateOf(0) }
    var errorMessage by remember(initialError) { mutableStateOf(initialError.orEmpty()) }
    var historyError by remember { mutableStateOf<String?>(null) }
    var slowRoom by remember { mutableStateOf(initialSlowRoom) }
    var cursorIndex by remember { mutableStateOf<Int?>(null) }
    var showHousePicker by remember { mutableStateOf(false) }
    var showLowPicker by remember { mutableStateOf(false) }

    // 宿舍目录（E21）：不硬编码房号；失败只影响「换宿舍」，已关注宿舍仍按 roomverify 展示。
    var rooms by remember { mutableStateOf(PowerRooms.sortRooms(initialRooms)) }
    var roomsLoading by remember { mutableStateOf(directoryRepository != null && rooms.isEmpty()) }
    var roomsError by remember { mutableStateOf<String?>(null) }
    var directoryToken by remember { mutableIntStateOf(0) }
    var staleSelection by remember { mutableStateOf(false) }
    LaunchedEffect(directoryRepository, directoryToken) {
        val repo = directoryRepository ?: return@LaunchedEffect
        roomsLoading = rooms.isEmpty()
        roomsError = null
        when (val result = runCatching { repo.load(force = directoryToken > 0) }.getOrNull()) {
            is PowerDirectoryResult.Success -> rooms = result.rooms
            is PowerDirectoryResult.Failure -> roomsError = result.message
            null -> roomsError = "宿舍目录加载失败"
        }
        roomsLoading = false
    }

    // 云端旧值（如历史版本写入的虚构房号）不在当前目录：回到未选择，但**不回写云端空值**。
    LaunchedEffect(rooms, sel) {
        if (rooms.isEmpty() || sel.isBlank()) return@LaunchedEffect
        if (!PowerRooms.contains(rooms, sel)) {
            staleSelection = true
            sel = ""
            row = null
            histories = emptyMap()
            compareExtraHistories = emptyMap()
            compareFetchedKeys = emptySet()
            compareLoading = false
            loadedRange = null
            cursorIndex = null
            slowRoom = false
            phase = PowerPhase.IDLE
        }
    }

    // H-04：从工作台「未关注宿舍」卡进入时，首帧直接弹出选择器（一步完成关注）。
    LaunchedEffect(Unit) {
        if (initialPickerOpen && phase == PowerPhase.IDLE && sel.isBlank()) {
            showHousePicker = true
        }
    }

    LaunchedEffect(sel, range, refreshToken, skipLoad) {
        if (skipLoad) return@LaunchedEffect
        if (session == null) {
            phase = PowerPhase.ERROR
            errorMessage = "请先完成身份验证后再查看电费"
            return@LaunchedEffect
        }
        if (sel.isBlank()) {
            phase = PowerPhase.IDLE
            return@LaunchedEffect
        }
        val force = refreshToken > 0
        historyError = null
        if (row == null || force) phase = PowerPhase.LOADING

        // 1) 当前值
        when (val result = repository.loadRow(sel, force)) {
            is PowerRowResult.Success -> row = result.row
            is PowerRowResult.Failure -> {
                if (row == null) {
                    errorMessage = result.message
                    phase = PowerPhase.ERROR
                    return@LaunchedEffect
                }
                historyError = result.message
            }
        }

        // 2) 24h（必需：慢频判定 + 区间/估算）
        var points24: List<PowerPoint> = histories[PowerRange.H24].orEmpty()
        when (val result = repository.loadHistory(sel, PowerRange.H24, force)) {
            is PowerHistoryResult.Success -> {
                points24 = result.points
                histories = histories + (PowerRange.H24 to result.points)
            }

            is PowerHistoryResult.Failure -> if (points24.isEmpty()) historyError = result.message
        }

        // 3) 慢频房判定（13/16 号楼 && 24h 变化 <6 次）
        slowRoom = PowerStats.isSlowRoom(sel, points24)

        // 4) 7d（估算必需）
        runCatchingHistory(
            repository = repository,
            sel = sel,
            rangeKey = PowerRange.D7,
            force = force,
            onSuccess = { histories = histories + (PowerRange.D7 to it) },
            onFailure = { if (histories[PowerRange.D7].isNullOrEmpty()) historyError = it },
        )

        // 5) 30d（始终加载：慢频房估算 + 「上次充值」跨区间查找都依赖 30d；云端历史只保留 30 天）
        runCatchingHistory(
            repository = repository,
            sel = sel,
            rangeKey = PowerRange.D30,
            force = force,
            onSuccess = { histories = histories + (PowerRange.D30 to it) },
            onFailure = { if (histories[PowerRange.D30].isNullOrEmpty()) historyError = it },
        )

        phase = PowerPhase.READY
        loadedRange = range
    }

    // 13/16 号楼主楼：隐藏 24h；切换宿舍时归位到 7d，切回实时房恢复进入前档位（不覆盖用户显式选择）。
    val building = remember(sel) { PowerRooms.buildingOf(sel) }
    LaunchedEffect(building) {
        if (!PowerCompareLogic.showRange(range, building)) {
            rangeBeforeHidden = range
            range = PowerCompareLogic.normRange(range, building)
        } else {
            rangeBeforeHidden?.let { previous ->
                if (PowerCompareLogic.showRange(previous, building)) range = previous
                rangeBeforeHidden = null
            }
        }
    }
    val visibleRanges = remember(building) {
        PowerCompareLogic.showRange(PowerRange.entries, building)
    }
    // 同期比较取数来源（网页 POWER.cmpSource 同口径）：H24→已加载 7d；D7→慢频房 30d / 其它隐藏 14d；D30→隐藏 70d。
    val compareSource = remember(range, slowRoom) { PowerCompareLogic.compareSource(range, slowRoom) }
    val compareHistory = remember(histories, compareExtraHistories, compareSource) {
        val loaded = compareSource.loadedRange
        if (loaded != null) {
            histories[loaded].orEmpty()
        } else {
            compareExtraHistories[compareSource.key].orEmpty()
        }
    }
    val compareResult = remember(range, compareHistory, refreshToken) {
        PowerCompareLogic.compare(range, compareHistory, clock())
    }

    // 隐藏窗口按需补拉（14d/70d）：等主数据完成、失败静默（不打扰主流程）、并发由仓储互斥 + 5min 缓存去重。
    LaunchedEffect(sel, compareSource.key, range, loadedRange, refreshToken, phase, skipLoad) {
        val hidden = compareSource.hiddenRange
        if (hidden == null) {
            compareLoading = false
            return@LaunchedEffect
        }
        if (skipLoad || phase != PowerPhase.READY || sel.isBlank() || session == null) {
            compareLoading = false
            return@LaunchedEffect
        }
        // 当前档位历史还没加载完 → 让路给主请求（回填后 loadedRange 变化会再触发一次）。
        if (loadedRange != range) {
            compareLoading = false
            return@LaunchedEffect
        }
        val force = refreshToken > 0
        if (!force && compareExtraHistories.containsKey(hidden.key)) {
            compareLoading = false
            compareFetchedKeys = compareFetchedKeys + hidden.key
            return@LaunchedEffect
        }
        compareLoading = true
        try {
            when (val result = repository.loadCompareHistory(sel, hidden, force)) {
                is PowerHistoryWindowResult.Success ->
                    compareExtraHistories = compareExtraHistories + (hidden.key to result.points)

                is PowerHistoryWindowResult.Failure -> Unit // 不打扰主流程；取数结束后按「同期数据不足」提示
            }
        } finally {
            compareFetchedKeys = compareFetchedKeys + hidden.key
            compareLoading = false
        }
    }

    val rowValue = row
    val state = PowerStats.stateOf(rowValue, low)
    val history24 = histories[PowerRange.H24].orEmpty()
    val history7 = histories[PowerRange.D7].orEmpty()
    val history30 = histories[PowerRange.D30].orEmpty()
    val selectedHistory = histories[range].orEmpty()

    // 取数已完成（含隐藏窗口补拉）、当前档已有采样但仍不可比 → 显示「同期数据不足」弱提示；
    // 补拉在途 / 当前档主数据尚未加载完时不显示（避免闪烁）。
    val compareSourceReady = compareSource.hiddenRange?.let { it.key in compareFetchedKeys } ?: true
    val compareHint = !compareResult.available &&
        !compareLoading &&
        compareSourceReady &&
        loadedRange == range &&
        selectedHistory.size >= 2

    val estimate = remember(rowValue, history24, history7, history30, slowRoom) {
        if (slowRoom) {
            PowerStats.estimateSlow(history30, rowValue)
        } else {
            PowerStats.estimate(history24, history7, rowValue)
        }
    }
    val slowUpdate = remember(history24) { PowerStats.slowUpdate(history24) }
    val rangeStats = remember(selectedHistory, rowValue) { PowerStats.deriveRange(selectedHistory, rowValue) }
    // 「上次充值」跨区间口径：实时房取 30d 全量历史里的最后一次上升（不随所选区间变化）；
    // 慢频房用 slowStats 的变化点结果（estimate.lastRecharge），避免日更采样噪声被当成充值。
    val crossRangeRecharge = remember(history30, slowRoom) {
        if (slowRoom) null else PowerStats.lastRecharge(history30)
    }
    val trend = remember(selectedHistory, range, sel) { PowerStats.trendLine(selectedHistory, PowerStats.trendLimit(range)).let { line ->
        if (line.empty && selectedHistory.isEmpty() && sel.isNotBlank()) line.copy(note = "当前区间暂无采样") else line
    } }
    val changeDots = remember(trend, slowRoom) {
        if (slowRoom) PowerStats.changeDots(trend.points) else emptyList()
    }
    val tiles = remember(rowValue, estimate, rangeStats, range, low, slowUpdate, crossRangeRecharge) {
        PowerStats.tilesOf(
            row = rowValue,
            estimate = estimate,
            rangeStats = rangeStats,
            range = range,
            low = low,
            slowUpdate = slowUpdate,
            lastRecharge = crossRangeRecharge,
        )
    }
    val bill = remember(rangeStats) { PowerStats.billOf(rangeStats) }
    val ringArc = remember(rowValue, estimate) { if (estimate.valid) PowerStats.ringArc(rowValue, estimate) else 0f }
    val noUpdate = remember(range, selectedHistory) { PowerStats.noUpdateText(range, selectedHistory) }

    LaunchedEffect(trend) { cursorIndex = null }

    val cursorText: String? = cursorIndex
        ?.let { trend.points.getOrNull(it) }
        ?.let { "剩余 ${PowerStats.fmtQ(it.q)} 度 · ${PowerStats.cursorLabel(it.t, range)}" }

    fun chooseRoom(rv: String) {
        val normalized = PowerRooms.normalizeSel(rv)
        if (normalized.isEmpty()) return
        showHousePicker = false
        staleSelection = false
        if (normalized == sel) return
        sel = normalized
        row = null
        histories = emptyMap()
        compareExtraHistories = emptyMap()
        compareFetchedKeys = emptySet()
        compareLoading = false
        loadedRange = null
        cursorIndex = null
        slowRoom = false
        phase = PowerPhase.LOADING
        scope.launch { writePowerSection(userDataRepository, normalized, low, clock()) }
    }

    fun chooseLow(value: Int) {
        showLowPicker = false
        val normalized = PowerStats.normLow(value)
        if (normalized == low) return
        low = normalized
        if (sel.isNotEmpty()) {
            scope.launch { writePowerSection(userDataRepository, sel, normalized, clock()) }
        }
    }

    ExpressiveBackground(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            ctTopBarRaw(
                title = "宿舍电费",
                onBack = onBack,
                actions = {
                    if (sel.isNotBlank()) {
                        IconButton(onClick = { refreshToken += 1 }) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新电量",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )

            when (phase) {
                PowerPhase.IDLE -> IdleGuide(
                    onPick = { showHousePicker = true },
                    hint = if (staleSelection) "原关注宿舍已失效，请重新选择" else null,
                )

                PowerPhase.LOADING -> LoadingState()
                PowerPhase.ERROR -> ErrorState(
                    message = errorMessage,
                    onRetry = { refreshToken += 1 },
                )

                PowerPhase.READY -> ReadyContent(
                    row = rowValue,
                    sel = sel,
                    low = low,
                    state = state,
                    ringArc = ringArc,
                    slowRoom = slowRoom,
                    reduceMotion = reduceMotion,
                    slowUpdateText = slowUpdate.text,
                    range = range,
                    cursorText = cursorText,
                    trend = trend,
                    changeDots = changeDots,
                    cursorIndex = cursorIndex,
                    rangeStats = rangeStats,
                    rangeStatsForBill = bill,
                    tiles = tiles,
                    noUpdateText = noUpdate,
                    historyError = historyError,
                    visibleRanges = visibleRanges,
                    compare = compareResult,
                    compareHint = compareHint,
                    onCompareDetail = { showCompareDetail = true },
                    onRangeChange = { range = it },
                    onCursor = { cursorIndex = it },
                    onPickHouse = { showHousePicker = true },
                    onLowClick = { showLowPicker = true },
                    onRetryHistory = { refreshToken += 1 },
                )
            }
        }

        if (showHousePicker) {
            HousePickerSheet(
                selectedRv = sel,
                rooms = rooms,
                loading = roomsLoading,
                error = roomsError,
                onRetry = { directoryToken += 1 },
                onPick = { chooseRoom(it) },
                onDismiss = { showHousePicker = false },
            )
        }
        if (showLowPicker) {
            LowThresholdSheet(
                current = low,
                onPick = { chooseLow(it) },
                onDismiss = { showLowPicker = false },
            )
        }
        if (showCompareDetail && compareResult.available) {
            CtLightAlertDialog(
                onDismissRequest = { showCompareDetail = false },
                title = { Text(compareResult.label) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(CtTokens.Spacing.elementGap)) {
                        Text(
                            text = compareResult.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = buildString {
                                append("当前周期用电 ")
                                append(PowerStats.fmtQ(compareResult.currentUse ?: 0.0))
                                append(" 度 · 上一周期 ")
                                append(PowerStats.fmtQ(compareResult.previousUse ?: 0.0))
                                append(" 度")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showCompareDetail = false }) { Text("知道了") }
                },
            )
        }
    }
}

// -----------------------------------------------------------------------------
// 状态页
// -----------------------------------------------------------------------------

private enum class PowerPhase { IDLE, LOADING, READY, ERROR }

@Composable
private fun IdleGuide(onPick: () -> Unit, modifier: Modifier = Modifier, hint: String? = null) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CtToolCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp),
                )
                Text(
                    text = "关注一个宿舍，查看剩余电量",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (!hint.isNullOrBlank()) {
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        CtToolPrimaryButton(text = "选择宿舍", onClick = onPick)
    }
}

@Composable
private fun LoadingState() {
    com.furina.classtools.ui.components.CtLoading(
        modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
        text = "电量加载中…",
    )
}

@Composable
private fun ErrorState(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CtToolCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(CtTokens.Spacing.cardGap),
            ) {
                Text(
                    text = "电费加载失败",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = message.ifBlank { "请稍后重试" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        CtToolPrimaryButton(text = "重试", onClick = onRetry)
    }
}

// -----------------------------------------------------------------------------
// 正常内容
// -----------------------------------------------------------------------------

@Composable
private fun ReadyContent(
    row: PowerRow?,
    sel: String,
    low: Int,
    state: PowerState,
    ringArc: Float,
    slowRoom: Boolean,
    reduceMotion: Boolean,
    slowUpdateText: String,
    range: PowerRange,
    cursorText: String?,
    trend: com.furina.classtools.data.power.TrendLine,
    changeDots: List<com.furina.classtools.data.power.TrendPoint>,
    cursorIndex: Int?,
    rangeStats: com.furina.classtools.data.power.RangeStats,
    rangeStatsForBill: com.furina.classtools.data.power.BillInfo,
    tiles: List<PowerTile>,
    noUpdateText: String,
    historyError: String?,
    visibleRanges: List<PowerRange>,
    compare: PowerCompareResult?,
    compareHint: Boolean,
    onCompareDetail: () -> Unit,
    onRangeChange: (PowerRange) -> Unit,
    onCursor: (Int?) -> Unit,
    onPickHouse: () -> Unit,
    onLowClick: () -> Unit,
    onRetryHistory: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(CtTokens.Spacing.cardGap),
    ) {
        PickRoomCard(label = row?.label.orEmpty().ifBlank { PowerRooms.labelOf(sel) }, onPick = onPickHouse)
        HeroCard(
            row = row,
            state = state,
            ringArc = ringArc,
            slowRoom = slowRoom,
        )
        androidx.compose.material3.TextButton(onClick = onLowClick) { Text("设置低电量阈值") }
        TrendSection(
            range = range,
            slowRoom = slowRoom,
            rangeStats = rangeStats,
            trend = trend,
            changeDots = changeDots,
            cursorIndex = cursorIndex,
            cursorText = cursorText,
            slowUpdateText = slowUpdateText,
            noUpdateText = noUpdateText,
            historyError = historyError,
            ranges = visibleRanges,
            reduceMotion = reduceMotion,
            onRangeChange = onRangeChange,
            onCursor = onCursor,
            onRetry = onRetryHistory,
        )
        TilesSection(
            tiles = tiles,
            bill = rangeStatsForBill,
            compare = compare,
            compareHint = compareHint,
            onCompareClick = onCompareDetail,
            onTileClick = { tile ->
                if (tile.clickable) onLowClick()
            },
        )
        Spacer(modifier = Modifier.navigationBarsPadding().height(8.dp))
    }
}

@Composable
private fun PickRoomCard(label: String, onPick: () -> Unit) {
    CtToolCard(
        modifier = Modifier
            .clip(RoundedCornerShape(CtRadius.hero))
            .clickable(onClick = onPick),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CtTokens.Spacing.cardGap),
        ) {
            Icon(
                imageVector = Icons.Rounded.Apartment,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "关注宿舍",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = label.ifBlank { "未选择" },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "›",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HeroCard(
    row: PowerRow?,
    state: PowerState,
    ringArc: Float,
    slowRoom: Boolean,
) {
    val brand = com.furina.classtools.ui.theme.LocalCtBrandColors.current
    val stateColor = when (state) {
        PowerState.LOW -> brand.powerLow
        PowerState.WARN -> brand.powerWarn
        PowerState.OK -> brand.powerPositive
        PowerState.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    CtToolCard(contentPadding = PaddingValues(horizontal = CtTokens.Spacing.cardPadding, vertical = CtTokens.Spacing.cardPadding)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (ringArc > 0f) RingGauge(progress = ringArc, accent = stateColor, diameter = 64.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CtSpace.xs)) {
                Text(
                    text = "剩余电量",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "${PowerStats.fmtMain(row?.q)} ${row?.unit ?: "度"}",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(CtTokens.Spacing.elementGap),
                    verticalArrangement = Arrangement.spacedBy(CtSpace.xxs),
                ) {
                    val scheme = MaterialTheme.colorScheme
                    val (container, content) = when (state) {
                        PowerState.LOW -> scheme.errorContainer to scheme.onErrorContainer
                        PowerState.WARN -> scheme.tertiaryContainer to scheme.onTertiaryContainer
                        PowerState.OK -> scheme.primaryContainer to scheme.onPrimaryContainer
                        PowerState.IDLE -> scheme.surfaceContainerHigh to scheme.onSurfaceVariant
                    }
                    CtPill(text = PowerStats.stateText(state), containerColor = container, contentColor = content)
                    if (slowRoom) {
                        CtPill(text = "日更", containerColor = scheme.tertiaryContainer, contentColor = scheme.onTertiaryContainer)
                    }
                }
                Text(
                    text = "更新 ${PowerStats.updText(row?.updatedAt).ifBlank { "—" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RingGauge(
    progress: Float,
    accent: Color,
    diameter: Dp,
) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(
        modifier = Modifier.size(diameter),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 9.dp.toPx()
            val inset = stroke / 2
            drawArc(
                color = track,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            drawArc(
                brush = Brush.sweepGradient(
                    listOf(
                        accent.copy(alpha = 0.55f),
                        accent,
                        accent.copy(alpha = 0.85f),
                    ),
                ),
                startAngle = 135f,
                sweepAngle = 270f * progress.coerceIn(0f, 1f),
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
    }
}

private data class PowerTrendFrame(
    val range: PowerRange,
    val trend: com.furina.classtools.data.power.TrendLine,
    val changeDots: List<com.furina.classtools.data.power.TrendPoint>,
    val rangeStats: com.furina.classtools.data.power.RangeStats,
)

@Composable
private fun TrendSection(
    range: PowerRange,
    slowRoom: Boolean,
    rangeStats: com.furina.classtools.data.power.RangeStats,
    trend: com.furina.classtools.data.power.TrendLine,
    changeDots: List<com.furina.classtools.data.power.TrendPoint>,
    cursorIndex: Int?,
    cursorText: String?,
    slowUpdateText: String,
    noUpdateText: String,
    historyError: String?,
    ranges: List<PowerRange>,
    reduceMotion: Boolean,
    onRangeChange: (PowerRange) -> Unit,
    onCursor: (Int?) -> Unit,
    onRetry: () -> Unit,
) {
    fun step(delta: Int) {
        val index = ranges.indexOf(range)
        if (index < 0) return
        ranges.getOrNull(index + delta)?.let(onRangeChange)
    }
    // 网页口径：区间内有充值跳变 → 标题追加「· 已折算充值」（曲线按折算剩余连续下降）。
    val trendTitle = range.title + if (trend.foldedRecharge > 0.0) " · 已折算充值" else ""

    CtToolCard(contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CtTokens.Spacing.elementGap),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = trendTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val subtitle = slowUpdateText.takeIf { it.isNotBlank() && !slowRoom }
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (slowRoom) {
                    CtPill(text = "日更", containerColor = MaterialTheme.colorScheme.tertiaryContainer)
                }
                if (rangeStats.recharge) {
                    CtPill(text = "期间有充值", containerColor = MaterialTheme.colorScheme.secondaryContainer)
                }
                // 异常扣减（水费从电费账户扣等）：网页趋势头 #pwDeduct「已忽略 N 次扣减」同口径。
                if (rangeStats.deduct.n > 0) {
                    CtPill(
                        text = "已忽略 ${rangeStats.deduct.n} 次扣减",
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    )
                }
            }
            // 区间按钮行：左右滑动切换区间（趋势图内的 x 轴拖动仍只查看采样点，不切档）。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalSwipe(
                        enabled = ranges.size > 1,
                        onSwipeLeft = { step(1) },
                        onSwipeRight = { step(-1) },
                    ),
            ) {
                CtToolSegmented(
                    options = ranges.map { it.label },
                    selectedIndex = ranges.indexOf(range).coerceAtLeast(0),
                    onSelect = { index -> ranges.getOrNull(index)?.let(onRangeChange) },
                )
            }
            if (cursorText != null) {
                Text(
                    text = cursorText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (historyError != null && trend.empty) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = historyError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRetry) { Text("重试") }
                }
            } else {
                val frame = PowerTrendFrame(
                    range = range,
                    trend = trend,
                    changeDots = changeDots,
                    rangeStats = rangeStats,
                )
                if (reduceMotion) {
                    TrendChartBody(
                        frame = frame,
                        slowRoom = slowRoom,
                        cursorIndex = cursorIndex,
                        onCursor = onCursor,
                    )
                } else {
                    var lastIndex by remember { mutableIntStateOf(ranges.indexOf(range)) }
                    val forward = ranges.indexOf(range) >= lastIndex
                    LaunchedEffect(range) { lastIndex = ranges.indexOf(range) }
                    // 切档滑动 + 淡入淡出（260ms），方向随区间前后变化。
                    AnimatedContent(
                        targetState = frame,
                        transitionSpec = {
                            if (forward) {
                                (slideInHorizontally(tween(260)) { it / 6 } + fadeIn(tween(260)))
                                    .togetherWith(slideOutHorizontally(tween(220)) { -it / 6 } + fadeOut(tween(180)))
                            } else {
                                (slideInHorizontally(tween(260)) { -it / 6 } + fadeIn(tween(260)))
                                    .togetherWith(slideOutHorizontally(tween(220)) { it / 6 } + fadeOut(tween(180)))
                            }
                        },
                        label = "powerTrend",
                    ) { shown ->
                        TrendChartBody(
                            frame = shown,
                            slowRoom = slowRoom,
                            cursorIndex = cursorIndex,
                            onCursor = onCursor,
                        )
                    }
                }
            }

            if (noUpdateText.isNotBlank()) {
                Text(
                    text = noUpdateText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (trend.flat && !trend.empty) {
                Text(
                    text = "该区间电量无明显变化",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TrendChartBody(
    frame: PowerTrendFrame,
    slowRoom: Boolean,
    cursorIndex: Int?,
    onCursor: (Int?) -> Unit,
) {
    // 图例补充（网页同口径）：充值折算总量 + 已忽略的异常扣减；「当前」始终是**真实剩余**。
    val legendExtras = buildList {
        if (frame.trend.foldedRecharge > 0.0) {
            add("充值 +${PowerStats.fmtDrop(frame.trend.foldedRecharge)} 度（已折算）")
        }
        val deductDeg = frame.rangeStats.deduct.deg
        if (deductDeg > 0.0) add("扣减 ${PowerStats.fmtDrop(deductDeg)} 度")
    }
    PowerTrendChart(
        trend = frame.trend,
        range = frame.range,
        slow = slowRoom,
        changeDots = frame.changeDots,
        cursorIndex = cursorIndex,
        onCursor = onCursor,
        yLabelHi = PowerStats.fmtQ(frame.trend.hi),
        yLabelMid = PowerStats.fmtQ(frame.trend.mid),
        yLabelLo = PowerStats.fmtQ(frame.trend.lo),
        legendStart = PowerStats.fmtQ(frame.trend.points.firstOrNull()?.q),
        // 真实剩余（不随折算变化；网页图例「当前」也用 row.q / d.end）
        legendCurrent = PowerStats.fmtQ(frame.trend.points.lastOrNull()?.q),
        legendDrop = PowerStats.fmtDrop(frame.rangeStats.drop),
        legendExtras = legendExtras,
    )
}

@Composable
private fun TilesSection(
    tiles: List<PowerTile>,
    bill: com.furina.classtools.data.power.BillInfo,
    compare: PowerCompareResult?,
    compareHint: Boolean,
    onCompareClick: () -> Unit,
    onTileClick: (PowerTile) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(CtTokens.Spacing.cardGap)) {
        tiles.chunked(2).forEach { rowTiles ->
            Row(horizontalArrangement = Arrangement.spacedBy(CtTokens.Spacing.cardGap), modifier = Modifier.fillMaxWidth()) {
                rowTiles.forEach { tile ->
                    Tile(
                        tile = tile,
                        modifier = Modifier.weight(1f),
                        // 网页把「较昨日/上周/上月同期」放在「区间用电」tile 内（#pwUseTile）独立一行
                        compare = if (tile.key == TILE_KEY_USE) compare else null,
                        compareHint = if (tile.key == TILE_KEY_USE) compareHint else false,
                        onCompareClick = onCompareClick,
                        onClick = { onTileClick(tile) },
                    )
                }
                if (rowTiles.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
        BillCard(bill = bill)
    }
}

@Composable
private fun Tile(
    tile: PowerTile,
    modifier: Modifier,
    onClick: () -> Unit,
    compare: PowerCompareResult? = null,
    compareHint: Boolean = false,
    onCompareClick: () -> Unit = {},
) {
    val accent = if (tile.highlight) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.onSurface
    CtToolCard(
        modifier = modifier.then(
            if (tile.clickable) {
                Modifier
                    .clip(RoundedCornerShape(CtRadius.hero))
                    .clickable(onClick = onClick)
            } else {
                Modifier
            },
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = tile.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (tile.ref) {
                    Text(
                        text = "参考",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                if (tile.clickable) {
                    Text(
                        text = "›",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = tile.value,
                    style = MaterialTheme.typography.headlineSmall,
                    color = accent,
                )
                if (tile.unit.isNotBlank()) {
                    Text(
                        text = " ${tile.unit}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
            }
            if (tile.sub.isNotBlank()) {
                Text(
                    text = tile.sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val availableCompare = compare?.takeIf { it.available }
            if (availableCompare != null) {
                val delta = availableCompare.percent ?: 0.0
                val tone = if (delta > 0.05) {
                    MaterialTheme.colorScheme.tertiary
                } else {
                    MaterialTheme.colorScheme.primary
                }
                val arrow = when {
                    delta > 0.05 -> "↑"
                    delta < -0.05 -> "↓"
                    else -> "→"
                }
                val basis = availableCompare.basisText.orEmpty()
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                val line = buildAnnotatedString {
                    // 基准（今日/本周/本月已用度数）用次要色弱化，百分比保留涨跌色/箭头。
                    if (basis.isNotBlank()) {
                        withStyle(SpanStyle(color = muted)) {
                            append(basis)
                            append(" · ")
                        }
                    }
                    withStyle(SpanStyle(color = tone)) {
                        append(availableCompare.label)
                        append(" ")
                        append(PowerCompareLogic.formatPercent(delta))
                        append(" ")
                        append(arrow)
                    }
                }
                Text(
                    // 独立一行、允许换行完整显示（对齐网页 `.pw-cmp`：white-space:normal，不再挤单行省略副标）
                    text = line,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .fillMaxWidth()
                        .clickable(onClick = onCompareClick)
                        .semantics {
                            // 颜色只区分增减，读屏需明确方向（无障碍：不依赖颜色传达信息）。
                            val direction = when {
                                delta > 0.05 -> "上升"
                                delta < -0.05 -> "下降"
                                else -> "持平"
                            }
                            contentDescription = buildString {
                                if (basis.isNotBlank()) {
                                    append(basis)
                                    append("，")
                                }
                                append(availableCompare.label)
                                append(" ")
                                append(direction)
                                append(" ")
                                append(PowerCompareLogic.formatPercent(kotlin.math.abs(delta)))
                                append("，点击查看说明")
                            }
                        },
                )
            } else if (compareHint) {
                // 取数完成但仍不可比：保留「同期数据不足」弱提示，不再整行静默消失（加载中由调用方屏蔽）。
                Text(
                    text = PowerCompareLogic.HINT_INSUFFICIENT,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun BillCard(bill: com.furina.classtools.data.power.BillInfo) {
    CtToolCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(CtTokens.Spacing.elementGap)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BillCell(label = "电价", value = bill.elecText, modifier = Modifier.weight(1f))
                BillCell(label = "区间电费", value = bill.feeText, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BillCell(label = "免费额度", value = bill.freeText, modifier = Modifier.weight(1f))
                BillCell(label = "水费", value = bill.waterText, modifier = Modifier.weight(1f))
            }
            if (bill.hasDeduct) {
                Text(
                    text = bill.deductText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun BillCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

// -----------------------------------------------------------------------------
// 弹层：关注宿舍 / 低电阈值
// -----------------------------------------------------------------------------

@Composable
private fun HousePickerSheet(
    selectedRv: String,
    rooms: List<RoomInfo>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val buildings = remember(rooms) { PowerRooms.buildingsOf(rooms) }
    var building by remember { mutableStateOf(PowerRooms.buildingOf(selectedRv)) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(buildings) {
        if (buildings.isNotEmpty() && building !in buildings) {
            building = PowerRooms.buildingOf(selectedRv).takeIf { it in buildings } ?: buildings.first()
        }
    }
    CtBottomSheet(onDismissRequest = onDismiss) {
        CtBottomSheetHeader(title = "关注宿舍")
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (rooms.isEmpty()) {
                DirectoryUnavailable(error = error, loading = loading, onRetry = onRetry)
            } else {
                // P-03：房间多时可直接搜索房间号/楼栋，结果跨楼栋展示。
                CtToolField(
                    label = "搜索房间号 / 楼栋",
                    value = query,
                    onValueChange = { query = it.take(20) },
                    placeholder = "例如 321 / 23号楼",
                    trailing = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "清除搜索")
                            }
                        }
                    },
                )
                if (query.isBlank()) {
                    CtChipGroup(
                        options = buildings.map { CtChipOption(key = it, label = it) },
                        selectedKeys = setOf(building),
                        onToggle = { building = it },
                        multiSelect = false,
                    )
                    val buildingRooms = PowerRooms.roomsOfBuilding(rooms, building)
                    buildingRooms.chunked(4).forEach { chunk ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            chunk.forEach { room ->
                                RoomButton(
                                    room = room,
                                    selected = room.rv == selectedRv,
                                    onClick = { onPick(room.rv) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(4 - chunk.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                } else {
                    val matches = remember(query, rooms) { PowerRooms.search(rooms, query).take(30) }
                    if (matches.isEmpty()) {
                        Text(
                            text = "未找到房间",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(CtTokens.Spacing.elementGap),
                        ) {
                            matches.forEach { room ->
                                val selected = room.rv == selectedRv
                                Surface(
                                    onClick = { onPick(room.rv) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(CtRadius.cardCompact),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = CtTokens.Spacing.elementGapLarge, vertical = CtTokens.Spacing.elementGap),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "${room.building} · ${room.room}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (selected) {
                                            Text("已关注", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        CtBottomSheetFooter(
            primaryText = "完成",
            onPrimary = onDismiss,
            secondaryText = "取消",
            onSecondary = onDismiss,
        )
    }
}

/**
 * 目录不可用态（加载中 / 失败 / 空目录）。
 *
 * 目录只用于「换宿舍」：已关注宿舍的展示与电量不受影响，所以这里只给一行说明 + 重试。
 */
@Composable
private fun DirectoryUnavailable(
    error: String?,
    loading: Boolean,
    onRetry: () -> Unit,
) {
    if (loading) {
        CtLoading(text = "加载宿舍列表…")
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (error.isNullOrBlank()) "宿舍目录为空" else "宿舍目录加载失败",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (!error.isNullOrBlank()) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        TextButton(onClick = onRetry) { Text("重试") }
    }
}

@Composable
private fun RoomButton(room: RoomInfo, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(CtRadius.cardCompact),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = CtTokens.Spacing.elementGap, vertical = CtTokens.Spacing.elementGapLarge),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(text = room.room, style = MaterialTheme.typography.titleSmall)
            if (selected) {
                Text(text = " ✓", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun LowThresholdSheet(
    current: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    CtBottomSheet(onDismissRequest = onDismiss) {
        CtBottomSheetHeader(title = "低电阈值", subtitle = "低于该电量标红；低于 2 倍为偏低")
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PowerStats.LOW_OPTIONS.chunked(4).forEach { chunk ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    chunk.forEach { value ->
                        val selected = value == current
                        Surface(
                            onClick = { onPick(value) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(CtRadius.cardCompact),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurface,
                        ) {
                            Text(
                                text = "$value",
                                style = MaterialTheme.typography.titleSmall,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    }
                    repeat(4 - chunk.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }
        CtBottomSheetFooter(
            primaryText = "完成",
            onPrimary = onDismiss,
            secondaryText = "取消",
            onSecondary = onDismiss,
        )
    }
}

// -----------------------------------------------------------------------------
// 工具
// -----------------------------------------------------------------------------

/** 写入 userdata v6 `power` section（sel/at/low；`at` 由 UserdataMerge.localView 镜像到顶层 at.power）。 */
private suspend fun writePowerSection(
    repository: UserDataRepository?,
    sel: String,
    low: Int,
    now: Long,
) {
    if (repository == null) return
    runCatching {
        val current = repository.currentSections.first()
        val next = LinkedHashMap<String, JsonElement>(current)
        next["power"] = buildJsonObject {
            put("sel", sel)
            put("at", now)
            put("low", PowerStats.normLow(low))
        }
        repository.updateCurrent(JsonObject(next))
    }
}

/** 读取历史：失败返回 null 并回传错误文案（供局部错误提示/重试）。 */
private suspend fun runCatchingHistory(
    repository: PowerRepository,
    sel: String,
    rangeKey: PowerRange,
    force: Boolean,
    onSuccess: (List<PowerPoint>) -> Unit,
    onFailure: (String) -> Unit,
) {
    when (val result = repository.loadHistory(sel, rangeKey, force)) {
        is PowerHistoryResult.Success -> onSuccess(result.points)
        is PowerHistoryResult.Failure -> onFailure(result.message)
    }
}

/** 安全读取 JsonPrimitive 字符串（不依赖外部扩展）。 */
private fun JsonElement?.asPlainString(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    return if (primitive.isString) primitive.content else null
}

/**
 * 工具页统一左右滑动：横向拖动超过 48dp 松手触发；只消费横向手势，不与页面纵向滚动冲突。
 */
private fun Modifier.horizontalSwipe(
    enabled: Boolean,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
): Modifier {
    if (!enabled) return this
    return pointerInput(enabled, onSwipeLeft, onSwipeRight) {
        val threshold = 48.dp.toPx()
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onHorizontalDrag = { change, dragAmount ->
                change.consume()
                total += dragAmount
            },
            onDragEnd = {
                when {
                    total <= -threshold -> onSwipeLeft()
                    total >= threshold -> onSwipeRight()
                }
                total = 0f
            },
            onDragCancel = { total = 0f },
        )
    }
}
