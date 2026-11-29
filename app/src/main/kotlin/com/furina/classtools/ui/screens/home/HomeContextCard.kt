package com.furina.classtools.ui.screens.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import com.furina.classtools.features.home.HOME_CONTENT_PERIOD_MS
import com.furina.classtools.features.home.HOME_RECENT_LIMIT
import com.furina.classtools.features.home.HOME_WEATHER_FRESH_MS
import com.furina.classtools.features.home.HomeContentPreferences
import com.furina.classtools.features.home.HomePhrase
import com.furina.classtools.features.home.HomePhraseBatch
import com.furina.classtools.features.home.HomePhraseContext
import com.furina.classtools.features.home.HomeRegion
import com.furina.classtools.features.home.HomeSolar
import com.furina.classtools.features.home.HomeTopic
import com.furina.classtools.features.home.LocalHomeContextSource
import com.furina.classtools.features.home.homeAtmosphere
import com.furina.classtools.features.home.cardFacts
import com.furina.classtools.features.home.homeCreditUrl
import com.furina.classtools.features.home.instantOrNull
import com.furina.classtools.features.home.loadHomeRegions
import com.furina.classtools.features.home.selectHomePhrase
import com.furina.classtools.features.home.localHomePhrases
import com.furina.classtools.features.home.validHomeSource
import com.furina.classtools.ui.components.CtCard
import com.furina.classtools.ui.navigation.navigationAccount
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
private data class ShownPhrase(
    val phrase: HomePhrase,
    val date: String,
    val time: HomeTopic,
    val weatherRegion: String?,
    val weatherTopic: HomeTopic?,
    val courseTopic: HomeTopic?,
    val courseOccurrence: Long?,
    val sourceExpiresAt: Long?,
    val openedAt: Long = 0,
    val period: Long,
    val solar: HomeSolar?,
    val classDay: Boolean,
    val refresh: Int,
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun HomeContextCard(
    session: Session,
    course: HomeCourseContext,
    now: Long,
    zone: ZoneId,
    active: Boolean,
    reduceMotion: Boolean,
    refresh: Int = 0,
) {
    val account = session.navigationAccount
    val app = LocalContext.current.applicationContext as? ClassToolsApp
    val openings = app?.openedAt ?: remember { flowOf(0L) }
    val openedAt by openings.collectAsStateWithLifecycle(initialValue = app?.openedAt?.value ?: 0L)
    val store = LocalAppSettingsStore.current
    val settingsFlow = remember(store, account) { store?.homeContent(account) ?: flowOf(HomeContentSettings()) }
    val settings by settingsFlow.collectAsStateWithLifecycle(initialValue = null)
    val preferences = settings?.preferences ?: HomeContentPreferences()
    val source = LocalHomeContextSource.current
    val region = rememberHomeRegion(preferences.regionId)
    val regionId = region?.id
    var readingWeather by remember(source, regionId) { mutableStateOf(source != null) }
    var weather by remember(source, regionId) { mutableStateOf(regionId?.let { source?.cachedWeather(it, now) }) }
    LaunchedEffect(source, regionId, active, settings != null, now / 60_000) {
        if (source != null && regionId != null && active && settings != null) {
            weather = source.weather(regionId, now)
            readingWeather = false
        }
    }
    val facts = weather?.takeIf { regionId != null && it.validFor(regionId, now) }
    LaunchedEffect(facts?.validTime, regionId, active) {
        val expires = instantOrNull(facts?.validTime)?.toEpochMilli()?.plus(HOME_WEATHER_FRESH_MS) ?: return@LaunchedEffect
        if (active && expires > now) {
            delay(expires - now)
            weather = null
        }
    }
    var content by remember(source) { mutableStateOf<HomePhraseBatch?>(null) }
    var readCachedContent by remember(source) { mutableStateOf(source == null) }
    LaunchedEffect(source, active, settings != null, preferences.onlineContent, now / 30_000, refresh) {
        if (source != null && active && settings != null && preferences.onlineContent) {
            source.cachedContent(now)?.let { content = it }
            readCachedContent = true
            content = source.content(now)
        }
    }
    val validContent = content?.takeIf { preferences.onlineContent && it.validAt(now) }
    val channel = validContent?.card
    val sections = channel?.show
    val rotation = validContent?.rotation
    val candidates = if (rotation == null) validContent?.entries.orEmpty() else emptyList()
    val local = rotation?.entries ?: localHomePhrases
    val period = now / HOME_CONTENT_PERIOD_MS
    val context = HomePhraseContext.at(now, zone, facts?.topicAt(now), course.topic, facts?.important == true,
        facts?.solarAt(now), !course.cached && course.topic == null && course.next?.dayOffset == 0)
    val date = context.date.toString()
    val cardFacts = context.cardFacts(preferences)
    val scopeKey = session.issuedAt
    val version = channel?.revision ?: period.toString()
    var saved by remember(account, scopeKey, version) { mutableStateOf<ShownPhrase?>(null) }
    var lastPick by remember(account, scopeKey) { mutableStateOf<String?>(null) }
    var recorded by rememberSaveable(account, scopeKey) { mutableStateOf<String?>(null) }
    var memorySeen by remember(account, scopeKey) { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var onScreen by remember { mutableStateOf(false) }
    val history = settings?.seen.orEmpty() + memorySeen
    val seed = (account.hashCode() * 31 + version.hashCode()) * 31 + refresh + openedAt.hashCode()

    fun qualifies(item: ShownPhrase): Boolean {
        val phrase = item.phrase
        if (channel != null) {
            return channel.show.phrase && channel.items.any { it.phrase() == phrase && it.allowed(cardFacts) }
        }
        if (item.period != period) return false
        if (rotation != null && phrase !in rotation.entries) return false
        if (rotation == null && !phrase.online && phrase !in local) return false
        if (!context.allows(phrase, preferences)) return false
        if (phrase.topic.isWeather && item.weatherRegion != regionId) return false
        if (phrase.topic.isCourse && item.courseOccurrence != course.occurrence) return false
        return !phrase.online || (item.sourceExpiresAt ?: 0) > now && validHomeSource(phrase.sourceUrl)
    }

    fun save(phrase: HomePhrase) {
        val expiry = if (phrase.online) instantOrNull(validContent?.expiresAt)?.toEpochMilli() else null
        saved = ShownPhrase(
            phrase, date, context.time, regionId, context.weather, course.topic, course.occurrence, expiry, openedAt,
            period, context.solar, context.classDay, refresh,
        )
        lastPick = phrase.id
    }

    val eligibleSaved = saved?.takeIf(::qualifies)
    val waitingForMatchingFact = saved?.let {
        (it.phrase.topic.isCourse && course.reloading && it.date == date) ||
            (it.phrase.topic.isWeather && it.weatherRegion == regionId && readingWeather &&
                it.date == date && it.time == context.time)
    } == true
    val provisional = remember(context, preferences, local, version) {
        if (channel != null) null else selectHomePhrase(context, preferences.copy(english = false, onlineContent = false),
            emptyList(), emptyMap(), now, seed, local = local)
    }

    LaunchedEffect(active, settings != null, preferences.funContent, preferences.tone, preferences.english,
        preferences.onlineContent, date, context.time, context.weather, context.course, context.importantWeather,
        regionId, course.occurrence, waitingForMatchingFact, eligibleSaved?.phrase?.id, openedAt, readCachedContent,
        version, context.solar, context.classDay, rotation?.revision, refresh) {
        if (!active || settings == null || !preferences.funContent || waitingForMatchingFact ||
            preferences.onlineContent && !readCachedContent) return@LaunchedEffect
        val contextChanged = saved?.let {
            (it.date != date || it.time != context.time) ||
                it.solar != context.solar ||
                it.classDay != context.classDay ||
                it.courseTopic != course.topic ||
                (context.urgentCourse && it.courseOccurrence != course.occurrence) ||
                (context.weather in setOf(HomeTopic.RAIN, HomeTopic.HEAT, HomeTopic.COOLING) &&
                    (it.weatherTopic != context.weather || it.weatherRegion != regionId))
        } == true
        val refreshed = saved?.openedAt != openedAt || saved?.refresh != refresh
        if (eligibleSaved != null && !contextChanged && !refreshed) return@LaunchedEffect
        val previous = lastPick ?: history.maxByOrNull { it.value }?.key
        if (channel != null) {
            val next = channel.pick(cardFacts, history, now, previous, seed)
            if (next != null) save(next.phrase()) else saved = null
            return@LaunchedEffect
        }
        selectHomePhrase(context, preferences, candidates, history, now, seed,
            excluding = previous.takeIf { contextChanged || refreshed }, local = local, manual = false)?.let(::save)
    }
    val phrase = if (preferences.funContent && sections?.phrase != false) eligibleSaved?.phrase ?: provisional else null
    val visible = active && onScreen
    LaunchedEffect(eligibleSaved, visible, store, openedAt) {
        val entry = eligibleSaved ?: return@LaunchedEffect
        val id = entry.phrase.id
        val record = "$version/$openedAt/$refresh/$id"
        if (!visible || entry.openedAt != openedAt || entry.refresh != refresh || record == recorded) return@LaunchedEffect
        withFrameNanos { }
        memorySeen = (memorySeen + (id to now)).toList().sortedByDescending { it.second }.take(HOME_RECENT_LIMIT).toMap()
        recorded = record
        try {
            store?.recordHomePhrase(account, id, now)
        } catch (_: java.io.IOException) {
            // The in-memory history still covers the current visit.
        }
    }

    val scene = if (preferences.funContent && sections?.atmosphere != false) homeAtmosphere(facts, now, context.time) else null
    val response = rememberHomeAtmosphereResponse(scene, account, scopeKey, active, preferences.motion && !reduceMotion)
    val greeting = HomeWorkbenchLogic.greeting(Instant.ofEpochMilli(now).atZone(zone).hour)
    val name = session.name.trim()
    if (sections != null && !sections.phrase && !sections.date && !sections.greeting &&
        !sections.weather && !sections.atmosphere) return

    CtCard(modifier = Modifier.testTag("home_context_card").semantics { testTagsAsResourceId = true }) {
        Column(verticalArrangement = Arrangement.spacedBy(CtSpace.xs)) {
            Row(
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
                            style = if (phrase.cardSize == "extraLarge" ||
                                (channel == null && phrase.translation != null && preferences.onlineContent &&
                                    validContent?.englishTypography == "extraLarge")
                            ) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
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
                    HomeAtmosphereIcon(scene, response)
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
            if (response?.showFeedback == true && scene != null) {
                Text(scene.feedback, style = CtText.caption, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("home_context_feedback").semantics { liveRegion = LiveRegionMode.Polite })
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
    val selected by produceState<HomeRegion?>(null, assets, id) {
        value = null
        value = withContext(Dispatchers.IO) { loadHomeRegions(assets).firstOrNull { it.id == id } ?: HomeRegion.minhou }
    }
    return selected?.takeIf { it.id == id || it.id == HomeRegion.minhou.id }
}

private val weatherZone = ZoneId.of("Asia/Shanghai")
private val weatherTime = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
