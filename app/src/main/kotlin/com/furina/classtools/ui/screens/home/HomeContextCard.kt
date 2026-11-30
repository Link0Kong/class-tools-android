package com.furina.classtools.ui.screens.home

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.furina.classtools.ClassToolsApp
import com.furina.classtools.data.session.Session
import com.furina.classtools.data.settings.HomeContentSettings
import com.furina.classtools.data.settings.LocalAppSettingsStore
import com.furina.classtools.features.home.HOME_RECENT_LIMIT
import com.furina.classtools.features.home.HOME_WEATHER_FRESH_MS
import com.furina.classtools.features.home.HomeAtmosphere
import com.furina.classtools.features.home.HomeContentPreferences
import com.furina.classtools.features.home.HomePhrase
import com.furina.classtools.features.home.HomePhraseBatch
import com.furina.classtools.features.home.HomeCardTime
import com.furina.classtools.features.home.HomeRegion
import com.furina.classtools.features.home.LocalHomeContextSource
import com.furina.classtools.features.home.homeAtmosphere
import com.furina.classtools.features.home.homeCreditUrl
import com.furina.classtools.features.home.instantOrNull
import com.furina.classtools.features.home.loadHomeRegions
import com.furina.classtools.perf.StartupWindow
import com.furina.classtools.ui.components.CtCard
import com.furina.classtools.ui.navigation.navigationAccount
import com.furina.classtools.ui.theme.LocalCtDarkTheme
import com.furina.classtools.ui.theme.CtSpace
import com.furina.classtools.ui.theme.CtText
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

private const val HOME_PHRASE_ROTATION_MS = 10 * 60_000L

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun HomeContextCard(
    session: Session,
    course: HomeCourseContext,
    now: Long,
    zone: ZoneId,
    active: Boolean,
    entered: Boolean = active,
    reduceMotion: Boolean,
    refresh: Int = 0,
) {
    val account = session.navigationAccount
    val store = LocalAppSettingsStore.current
    val settingsFlow = remember(store, account) { store?.homeContent(account) ?: flowOf(HomeContentSettings()) }
    val settings by key(settingsFlow) { settingsFlow.collectAsStateWithLifecycle(initialValue = null) }
    val preferences = settings?.preferences ?: HomeContentPreferences()
    val source = LocalHomeContextSource.current
    val region = rememberHomeRegion(preferences.regionId)
    val regionId = region?.id
    var weather by remember(source, regionId, account, session.issuedAt) { mutableStateOf(regionId?.let { source?.cachedWeather(it, now) }) }
    LaunchedEffect(source, regionId, account, session.issuedAt, active, settings != null, now / 60_000) {
        if (source != null && regionId != null && active && settings != null) {
            // android-05：天气不是首屏渲染必需（卡片先出日期/问候/缓存天气），冷启动时让路首屏数据。
            StartupWindow.awaitFirstScreenWindow()
            weather = source.weather(regionId, now)
        }
    }
    val facts = weather?.takeIf { regionId != null && it.validFor(regionId, now) }
    LaunchedEffect(facts, regionId, account, session.issuedAt, active) {
        val expires = instantOrNull(facts?.validTime)?.toEpochMilli()?.plus(HOME_WEATHER_FRESH_MS) ?: return@LaunchedEffect
        if (active && expires > now) {
            delay(expires - now)
            if (weather == facts) weather = null
        }
    }
    val context = HomeCardTime.at(now, zone)
    val scopeKey = session.issuedAt
    val app = LocalContext.current.applicationContext as? ClassToolsApp
    val openings = remember(app) { app?.openedAt ?: flowOf(1L) }
    val openedAt by openings.collectAsStateWithLifecycle(initialValue = app?.openedAt?.value ?: 1L)
    val rotationSlot = now / HOME_PHRASE_ROTATION_MS
    var content by remember(account, scopeKey) { mutableStateOf<HomePhraseBatch?>(null) }
    var selected by remember(account, scopeKey) { mutableStateOf<HomePhrase?>(null) }
    var selectedId by rememberSaveable(account, scopeKey) { mutableStateOf<String?>(null) }
    var lastOpening by rememberSaveable(account, scopeKey) { mutableLongStateOf(-1L) }
    var lastRotationSlot by rememberSaveable(account, scopeKey) { mutableLongStateOf(-1L) }
    var lastManualRefresh by rememberSaveable(account, scopeKey) { mutableIntStateOf(-1) }
    var memorySeen by remember(account, scopeKey) { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var onScreen by remember { mutableStateOf(false) }
    val latestContext by rememberUpdatedState(context)
    val latestHistory by rememberUpdatedState(settings?.seen.orEmpty() + memorySeen)
    val latestNow by rememberUpdatedState(now)

    val contentEnabled = settings != null && preferences.funContent && preferences.onlineContent
    LaunchedEffect(account, scopeKey, source, entered, active, contentEnabled, refresh, rotationSlot, openedAt) {
        if (!entered || !active || !contentEnabled || openedAt <= 0 || source == null) return@LaunchedEffect
        if (lastOpening == openedAt && lastRotationSlot == rotationSlot && lastManualRefresh == refresh) {
            if (selected == null && selectedId != null) {
                val cached = source.cachedContent(latestNow)
                content = cached
                selected = cached?.card?.items?.firstOrNull { it.id == selectedId }?.phrase()
            }
            return@LaunchedEffect
        }
        // android-05：在线文案/短语不是首屏渲染必需（无缓存时卡片先显示日期/问候），冷启动时让路首屏数据。
        StartupWindow.awaitFirstScreenWindow()
        val batch = source.content(latestNow)?.takeIf { it.validAt(latestNow) }
        lastOpening = openedAt
        lastRotationSlot = rotationSlot
        lastManualRefresh = refresh
        if (batch == null && content?.validAt(latestNow) == true) return@LaunchedEffect
        val history = latestHistory
        val previous = selectedId ?: history.maxByOrNull { it.value }?.key
        val seed = (account.hashCode() * 31 + latestNow.hashCode()) * 31 + refresh
        content = batch
        selected = batch?.card?.pick(preferences.english, history, latestNow, previous, seed)?.phrase()
        selected?.let { selectedId = it.id }
    }
    val sections = content?.card?.show
    val phrase = selected.takeIf { preferences.funContent && preferences.onlineContent && content?.validAt(now) == true }
    val visible = active && onScreen
    LaunchedEffect(phrase?.id, visible, store) {
        val id = phrase?.id ?: return@LaunchedEffect
        if (!visible) return@LaunchedEffect
        withFrameNanos { }
        val shownAt = latestNow
        memorySeen = (memorySeen + (id to shownAt)).toList().sortedByDescending { it.second }.take(HOME_RECENT_LIMIT).toMap()
        try {
            store?.recordHomePhrase(account, id, shownAt)
        } catch (_: java.io.IOException) {
            // The in-memory history still covers the current visit.
        }
    }

    val scene = if (preferences.funContent && sections?.atmosphere != false) homeAtmosphere(facts, now, context.time) else null
    val motion = preferences.motion && !reduceMotion
    val response = rememberHomeAtmosphereResponse(
        scene, account, scopeKey, active, motion && facts?.important != true &&
            scene != HomeAtmosphere.HEAVY_RAIN,
        regionId, facts, sections, context.date, LocalCtDarkTheme.current,
    )
    val greeting = HomeWorkbenchLogic.greeting(Instant.ofEpochMilli(now).atZone(zone).hour)
    val name = session.name.trim()
    val hasText = sections == null || sections.date || sections.greeting || phrase != null
    val showWeather = sections?.weather != false && facts != null && region != null
    if (!hasText && !showWeather && scene == null) return

    CtCard(modifier = Modifier.testTag("home_context_card").semantics { testTagsAsResourceId = true }) {
        Column {
            Column(verticalArrangement = Arrangement.spacedBy(CtSpace.xs)) {
                if (hasText || scene != null) Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CtSpace.xs),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CtSpace.xs)) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(CtSpace.sm),
                            verticalArrangement = Arrangement.spacedBy(CtSpace.xxs),
                        ) {
                            if (sections?.date != false) Text(HomeWorkbenchLogic.dateText(context.date), style = CtText.label,
                                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("home_context_date"))
                            if (sections?.greeting != false) Text(if (name.isEmpty()) greeting else "$greeting，$name", style = CtText.label,
                                color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("home_context_greeting"))
                        }
                        if (phrase != null) {
                            Text(phrase.text,
                                modifier = Modifier.testTag("home_context_phrase").onGloballyPositioned {
                                    onScreen = it.boundsInWindow().height > 0f
                                },
                                style = if (phrase.cardSize == "extraLarge") MaterialTheme.typography.headlineSmall
                                    else MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface)
                            phrase.translation?.takeIf { it.isNotBlank() }?.let { translation ->
                                Text(translation, style = CtText.caption, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("home_context_translation"))
                            }
                            phrase.credit?.let { credit ->
                                val color = MaterialTheme.colorScheme.onSurfaceVariant
                                val url = homeCreditUrl(phrase.sourceUrl)
                                val label = if (url == null) AnnotatedString(credit) else buildAnnotatedString {
                                    val style = TextLinkStyles(style = SpanStyle(color = color, textDecoration = TextDecoration.Underline))
                                    withLink(LinkAnnotation.Url(url, style)) { append(credit) }
                                }
                                Text(label, style = CtText.caption, color = color, modifier = Modifier.testTag("home_context_source"))
                            }
                        }
                    }
                    if (scene != null && response != null) {
                        key(response) { HomeAtmosphereIcon(scene, response) }
                    }
                }
                if (sections?.weather != false && facts != null && region != null) {
                    if (phrase != null) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    val temperature = facts.temperatureC?.let { it.roundToInt().toString() + " ℃" }
                    val time = instantOrNull(facts.validTime)?.atZone(weatherZone)?.format(weatherTime)
                    Text(listOfNotNull(region.label, facts.conditionText, temperature, time).joinToString(" · "),
                        style = if (facts.important) CtText.body else CtText.label,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("home_context_weather"))
                    val creditColor = MaterialTheme.colorScheme.onSurfaceVariant
                    val credit = remember(facts.attributions, creditColor) { weatherCredit(facts.attributions, creditColor) }
                    Text(credit, style = CtText.caption, color = creditColor)
                }
            }
            if (scene != null && response != null) key(response, motion) {
                Box(if (motion) Modifier.animateContentSize() else Modifier) {
                    if (response.showFeedback) {
                        Text(scene.feedback, style = CtText.caption, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = CtSpace.xs).testTag("home_context_feedback").semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }
        }
    }
}

private fun weatherCredit(attributions: List<String>, color: Color): AnnotatedString = buildAnnotatedString {
    val names = (listOf("和风天气") + attributions.filterNot { "://" in it }).distinct()
    val styles = TextLinkStyles(style = SpanStyle(color = color, textDecoration = TextDecoration.None))
    val links = attributions.distinct().mapNotNull { value ->
        val uri = runCatching { URI(value) }.getOrNull()
        uri?.takeIf { it.scheme.equals("https", ignoreCase = true) && it.userInfo == null && it.host != null }
    }
    val qweather = links.firstOrNull { it.host == "qweather.com" || it.host.endsWith(".qweather.com") }
    if (qweather == null) {
        append(names.joinToString(" · "))
    } else {
        withLink(LinkAnnotation.Url(qweather.toString(), styles)) { append(names.joinToString(" · ")) }
    }
    links.filterNot { it == qweather }.forEach { link ->
        append(" · ")
        withLink(LinkAnnotation.Url(link.toString(), styles)) { append(link.host) }
    }
}

@Composable
private fun rememberHomeRegion(id: String?): HomeRegion? {
    if (id == null || id == HomeRegion.minhou.id) return HomeRegion.minhou
    val assets = LocalContext.current.assets
    val selected by key(assets, id) {
        produceState<HomeRegion?>(null) {
            value = withContext(Dispatchers.IO) { loadHomeRegions(assets).firstOrNull { it.id == id } ?: HomeRegion.minhou }
        }
    }
    return selected?.takeIf { it.id == id || it.id == HomeRegion.minhou.id }
}

private val weatherZone = ZoneId.of("Asia/Shanghai")
private val weatherTime = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
