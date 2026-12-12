package com.furina.classtools.ui.screens.knowledge

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.furina.classtools.ui.theme.rememberReduceMotion
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.furina.classtools.data.knowledge.KnowledgeEngine
import com.furina.classtools.data.knowledge.KnowledgeReaderApi
import com.furina.classtools.data.session.Session
import com.furina.classtools.ui.components.CtTopBar
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.objects(key: String): List<JSONObject> {
    val list = optJSONArray(key) ?: return emptyList()
    return (0 until list.length()).mapNotNull(list::optJSONObject)
}

private fun JSONArray.strings() = (0 until length()).map(::optString)

private fun event(type: String) = JSONObject().put("type", type)

@Composable
internal fun NativeKnowledgeReader(
    session: Session,
    address: String,
    transport: KnowledgeReaderApi? = null,
    modelDispatcher: CoroutineDispatcher = Dispatchers.Default,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val events = remember(address, session.token) { Channel<JSONObject>(Channel.UNLIMITED) }
    val api = remember(session.token, transport) { transport ?: KnowledgeReaderApi(session.token) }
    var page by remember(address, session.token) { mutableStateOf(JSONObject()) }
    var error by remember(address, session.token) { mutableStateOf("") }
    val values = remember(address, session.token) { mutableStateMapOf<String, String>() }
    val reduceMotion = rememberReduceMotion()
    var liveJob by remember { mutableStateOf<Job?>(null) }
    fun refreshLab(id: String, immediate: Boolean = false) {
        liveJob?.cancel()
        liveJob = scope.launch {
            if (!immediate) delay(45)
            events.trySend(event("labInput").put("key",id).put("values", JSONObject(values.toMap())))
        }
    }
    val changed = remember(address, session.token) { mutableMapOf<String, String>() }
    var export by remember(address, session.token) { mutableStateOf<ByteArray?>(null) }
    val picker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            val contents = export
            export = null
            if (uri != null && contents != null)
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                                it.write(contents)
                            }
                        }
                    } catch (e: Exception) {
                        error = e.localizedMessage.orEmpty()
                    }
                }
        }
    fun action(key: String) {
        liveJob?.cancel()
        events.trySend(event("action").put("key", key).put("values", JSONObject(values.toMap())))
        changed.clear()
    }
    val goBack = {
        events.trySend(event("back").put("values", JSONObject(values.toMap())))
        Unit
    }
    BackHandler(onBack = if (page.length() == 0) close else goBack)
    DisposableEffect(events) { onDispose { events.close() } }
    LaunchedEffect(address, events) {
        try {
            val engine =
                withContext(modelDispatcher) {
                    KnowledgeEngine(
                        context.assets.open("knowledge/reader.js").bufferedReader().use {
                            it.readText()
                        }
                    )
                }
            val link = Uri.parse(address)
            events.send(
                event("start")
                    .put("section", link.fragment ?: "home")
                    .put("article", link.getQueryParameter("article") ?: "")
                    .put("share", link.getQueryParameter("share") ?: "")
                    .put("lab", link.getQueryParameter("lab") ?: "")
                    .put("block", link.getQueryParameter("block") ?: "")
            )
            for (input in events) {
                if (input.optString("type") == "reply" && changed.isNotEmpty()) {
                    input.put("values", JSONObject(changed.toMap()))
                    changed.clear()
                }
                val out = withContext(modelDispatcher) { JSONObject(engine.send(input.toString())) }
                out.optJSONObject("page")?.let { next ->
                    values.clear()
                    for (c in next.objects("cards")) for (f in c.objects("fields")) values[
                        f.getString("id")] = f.optString("value")
                    page = next
                    error = ""
                }
                for (e in out.objects("effects")) launch {
                    val reply = event("reply").put("id", e.getInt("id")).put("status", 200)
                    try {
                        when (e.getString("kind")) {
                            "api",
                            "offlineRuntime" -> {
                                val runtime = e.getString("kind") == "offlineRuntime"
                                val path = e.optString("path")
                                val result =
                                    api.read(
                                        path,
                                        e.optString("method", "GET"),
                                        e.optString("body"),
                                        e.optBoolean("anonymous"),
                                        runtime,
                                    )
                                val text = result.bytes.toString(Charsets.UTF_8)
                                if (result.status == 404 && path.startsWith("feed?")) {
                                    // 旧版知识服务没有 /feed：相关阅读降级为空列表，不把 404 显示给读者。
                                    reply.put("status", 200)
                                        .put("data", JSONObject().put("items", JSONArray()))
                                } else {
                                    reply
                                        .put("status", result.status)
                                        .put(
                                            "data",
                                            if (runtime) text
                                            else
                                                runCatching { JSONObject(text) }
                                                    .getOrDefault(JSONObject()),
                                        )
                                }
                            }
                            "copy" -> context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.setPrimaryClip(android.content.ClipData.newPlainText("代码",e.getString("text")))
                            "delay" -> delay(e.getString("text").toLong().coerceIn(40L,3000L))
                            "file" -> {
                                val r = api.read(e.getString("path"), anonymous=e.optBoolean("anonymous"))
                                check(r.status == 200) { "文件不可用，请重新验证权限" }
                                export = r.bytes
                                picker.launch(e.getString("name"))
                            }
                            "save",
                            "poster" -> {
                                val source = e.getString("text")
                                export =
                                    withContext(Dispatchers.Default) {
                                        if (e.getString("kind") == "poster") knowledgePoster(source)
                                        else source.toByteArray()
                                    }
                                picker.launch(e.getString("name"))
                            }
                            "link" -> {
                                val uri = Uri.parse(e.getString("url"))
                                if (uri.scheme in setOf("https", "http"))
                                    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                            }
                            "share" ->
                                context.startActivity(
                                    Intent.createChooser(
                                        Intent(Intent.ACTION_SEND)
                                            .setType("text/plain")
                                            .putExtra(Intent.EXTRA_TEXT, e.getString("text")),
                                        "分享知识文章",
                                    )
                                )
                            "close" -> {
                                close()
                                return@launch
                            }
                        }
                    } catch (t: CancellationException) {
                        throw t
                    } catch (t: Exception) {
                        reply.put("status", 0).put("message", t.localizedMessage ?: "操作失败")
                    }
                    events.trySend(reply)
                }
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Exception) {
            error = t.localizedMessage ?: "无法打开阅读器"
        }
    }
    LaunchedEffect(owner, events) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (isActive) {
                    events.trySend(event("resume"))
                    delay(30_000)
                }
            } finally { events.trySend(event("pause")) }
        }
    }
    val state = rememberLazyListState()
    val route = page.optString("key")
    val populated = page.optJSONArray("cards")?.length()?.let { it > 0 } == true
    val entrance = remember(route, populated) { Animatable(if (populated && !reduceMotion) 0f else 1f) }
    var expanding by remember(route) { mutableStateOf(false) }
    var manual by remember(route) { mutableStateOf(false) }
    LaunchedEffect(route,populated,page.optString("jump")) {
        val id = page.optString("jump")
        val index = page.objects("cards").indexOfFirst { it.optString("anchor")==id }
        if(id.isNotEmpty() && index>=0) state.scrollToItem(index)
        else if (!populated) state.scrollToItem(0)
        if (entrance.value < 1f) {
            expanding = id.isEmpty() && route.startsWith("article/")
            if (reduceMotion) entrance.snapTo(1f)
            else entrance.animateTo(1f, tween(if(expanding) 285 else 145))
        }
    }
    LaunchedEffect(state,route) {
        snapshotFlow { state.isScrollInProgress }.collect { if(it) manual=true }
    }
    LaunchedEffect(events,state) {
        snapshotFlow {
            val visible = state.layoutInfo.visibleItemsInfo
            val cards = page.objects("cards")
            val index = visible.firstOrNull()?.index ?: 0
            val anchor = cards.getOrNull(index)?.optString("anchor").orEmpty()
            val ids = visible.mapNotNull { cards.getOrNull(it.index)?.optString("anchor") }
            Triple(anchor, visible.isNotEmpty() && visible.last().index >= cards.size - 2, ids)
        }.distinctUntilChanged().collect { (anchor,more,ids) ->
            if(page.optString("key").startsWith("article/") && ids.isNotEmpty())
                events.trySend(event("viewport").put("manual",manual).put("key",anchor).put("more",more)
                    .put("visible",JSONArray(ids)).put("values",JSONObject(values.toMap())))
        }
    }
    Column(Modifier.fillMaxSize()) {
        CtTopBar(
            page.optString("title", "知识工坊"),
            onBack = if (page.length() == 0) close else goBack,
        )
        if (page.optBoolean("loading") || page.length() == 0 && error.isEmpty())
            LinearProgressIndicator(Modifier.fillMaxWidth())
        val feedback = error.ifBlank { page.optString("message") }
        if (feedback.isNotBlank())
            Text(feedback, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error)
        LazyColumn(
            modifier = Modifier.graphicsLayer {
                alpha = entrance.value
                if (expanding && !reduceMotion) { scaleX = .93f + .07f*alpha; scaleY = scaleX }
            },
            state = state,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val cards = page.objects("cards")
            items(cards.size) { i ->
                val c = cards[i]
                val kind = c.optString("style")
                val paper = kind == "prose"
                val lab = kind == "lab" || kind == "sequence"
                val palette = MaterialTheme.colorScheme
                Card(
                    modifier=Modifier.fillMaxWidth(),
                    shape=RoundedCornerShape(if(paper) 8.dp else 22.dp),
                    colors=CardDefaults.cardColors(containerColor=when {
                        lab -> palette.surfaceContainerHigh
                        paper -> palette.surface
                        kind == "hero" -> palette.secondaryContainer
                        else -> palette.surfaceContainerLow
                    })
                ) {
                    Column(
                        Modifier.padding(if (paper) 18.dp else 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (c.optString("title").isNotEmpty())
                            Text(c.getString("title"), style = if(kind=="hero") MaterialTheme.typography.headlineMedium
                                else MaterialTheme.typography.titleLarge, fontWeight=FontWeight.SemiBold,
                                fontFamily=if(kind=="hero")FontFamily.Serif else null)
                        if (c.has("progress")) LinearProgressIndicator(
                            progress = { c.optDouble("progress",0.0).toFloat().coerceIn(0f,1f) },
                            modifier = Modifier.fillMaxWidth())
                        c.optJSONArray("lines")?.strings()?.forEachIndexed { n, line ->
                            val style = c.optJSONArray("lineStyles")?.optString(n).orEmpty()
                            val heading = style.startsWith("h")
                            val size = (when(style) { "h1" -> 26; "h2" -> 23; else -> if(heading)20 else 16 } *
                                page.optDouble("scale",1.0))
                            Text(line,
                                fontSize=size.sp, lineHeight=(size * if(paper) 1.82 else 1.5).sp,
                                fontWeight=if (heading || style=="strong") FontWeight.SemiBold else FontWeight.Normal,
                                fontFamily=when {
                                    heading -> FontFamily.Serif
                                    kind=="code" || style=="code" -> FontFamily.Monospace
                                    else -> null
                                })
                        }
                        val cells = c.objects("cells")
                        if (cells.isNotEmpty()) Row(
                            Modifier.fillMaxWidth().background(Color(0xFF142D49),RoundedCornerShape(14.dp))
                                .horizontalScroll(rememberScrollState()).padding(14.dp),
                            horizontalArrangement=Arrangement.spacedBy(6.dp)
                        ) {
                            for (cell in cells) {
                                val active=cell.optBoolean("active")
                                val value=cell.optString("value")
                                val slide=remember(value) { Animatable(if(reduceMotion)0f else cell.optInt("shift")*50f) }
                                LaunchedEffect(value) {
                                    val ms=cell.optInt("duration")
                                    if(ms>0 && !reduceMotion) slide.animateTo(0f,tween(ms)) else slide.snapTo(0f)
                                }
                                Text(value, modifier=Modifier.offset { androidx.compose.ui.unit.IntOffset(slide.value.dp.roundToPx(),0) }
                                    .widthIn(min=44.dp).background(when {
                                        active -> Color(0xFF99F1DC)
                                        cell.optBoolean("changed") -> Color(0xFF176982)
                                        else -> Color(0xFF355578)
                                    },RoundedCornerShape(9.dp)).padding(9.dp),
                                    color=if(active)Color(0xFF142D49) else Color.White,
                                    textAlign=TextAlign.Center,fontWeight=FontWeight.Bold)
                            }
                        }
                        for (m in c.objects("media")) NativeKnowledgeImage(m, api)
                        val graph = c.objects("graph")
                        if (graph.isNotEmpty()) {
                            val colors =
                                listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.tertiary,
                                    MaterialTheme.colorScheme.secondary,
                                )
                            Canvas(Modifier.fillMaxWidth().height(158.dp)) {
                                graph.forEachIndexed { index, line ->
                                    val coords = line.getJSONArray("points")
                                    fun xy(j: Int): Offset {
                                        val v = coords.getJSONArray(j)
                                        return Offset(
                                            v.getDouble(0).toFloat() * size.width,
                                            v.getDouble(1).toFloat() * size.height,
                                        )
                                    }
                                    for (j in 1 until coords.length()) drawLine(
                                        colors[index % colors.size],
                                        xy(j - 1),
                                        xy(j),
                                        2.dp.toPx(),
                                    )
                                }
                            }
                        }
                        c.optJSONArray("table")
                            ?.takeIf { it.length() > 0 }
                            ?.let { table ->
                                Column(Modifier.horizontalScroll(rememberScrollState())) {
                                    for (n in 0 until table.length()) Row {
                                        for (s in table.getJSONArray(n).strings()) Text(
                                            s,
                                            Modifier.width(118.dp).padding(4.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        for (f in c.objects("fields")) {
                            val id = f.getString("id")
                            val opts = f.optJSONArray("options")?.strings().orEmpty()
                            val change: (String) -> Unit = {
                                values[id] = it
                                changed[id] = it
                                if (kind=="lab") refreshLab(id)
                            }
                            if (f.optBoolean("range")) {
                                val min = f.getDouble("min").toFloat()
                                val max = f.getDouble("max").toFloat()
                                Text(f.getString("label") + " · " + values[id].orEmpty())
                                Slider(
                                    value = (values[id]?.toFloatOrNull() ?: min).coerceIn(min, max),
                                    onValueChange = { n ->
                                        val step = f.optDouble("step", 1.0)
                                        change(
                                            (min + Math.round((n - min) / step) * step)
                                                .coerceIn(min.toDouble(), max.toDouble())
                                                .toString()
                                        )
                                    },
                                    valueRange = min..max,
                                    onValueChangeFinished = { if(kind=="lab") refreshLab(id,true) },
                                )
                            } else if (opts.isEmpty())
                                OutlinedTextField(
                                    values[id].orEmpty(),
                                    change,
                                    Modifier.fillMaxWidth(),
                                    label = { Text(f.getString("label")) },
                                    singleLine = !f.optBoolean("multiline"),
                                )
                            else {
                                var open by remember(id) { mutableStateOf(false) }
                                Box {
                                    OutlinedButton({ open = true }) {
                                        Text(f.getString("label") + " · " + values[id].orEmpty())
                                    }
                                    DropdownMenu(open, { open = false }) {
                                        opts.forEach { v ->
                                            DropdownMenuItem(
                                                { Text(v) },
                                                {
                                                    change(v)
                                                    open = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (b in c.objects("buttons")) {
                                if (b.optBoolean("primary"))
                                    Button({ action(b.getString("key")) }) {
                                        Text(b.getString("label"))
                                    }
                                else
                                    TextButton({ action(b.getString("key")) }) {
                                        Text(b.getString("label"))
                                    }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeKnowledgeImage(media: JSONObject, api: KnowledgeReaderApi) {
    val path = media.optString("path")
    val svg = media.optString("svg")
    val bitmap by
        produceState<android.graphics.Bitmap?>(null, path, svg, api) {
            value =
                try {
                    val result =
                        if (svg.isNotEmpty()) "image/svg+xml" to svg.toByteArray()
                        else {
                            val r = api.read(path, anonymous = media.optBoolean("anonymous"))
                            require(r.status == 200)
                            r.mime to r.bytes
                        }
                    withContext(Dispatchers.Default) {
                        KnowledgeCoverImages.decode(result.first, result.second, article = true)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
        }
    if (bitmap != null)
        Image(
            bitmap!!.asImageBitmap(),
            media.optString("alt"),
            Modifier.fillMaxWidth().heightIn(max = 300.dp),
        )
    else if (media.optString("alt").isNotEmpty())
        Text(media.getString("alt"), style = MaterialTheme.typography.labelMedium)
}
