package com.furina.classtools.ui.screens.chsi

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.furina.classtools.data.network.ApiClient
import com.furina.classtools.data.network.ApiResult
import com.furina.classtools.ui.screens.scan.CameraPreview
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private class ArchivePort(val receive: (String) -> Unit) {
    @JavascriptInterface fun postMessage(value: String) = receive(value)
}

private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
private val links = listOf("https://my.chsi.com.cn/archive/index.jsp", "https://my.chsi.com.cn/archive/bab/index.jsp",
    "https://www.chsi.com.cn/xlcx/bgcx.jsp")

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChsiScreen(api: ApiClient, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var runtime by remember { mutableStateOf<WebView?>(null) }
    var state by remember { mutableStateOf(JSONObject()) }
    var input by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf("") }
    fun run(id: String, value: String = "") {
        message = ""
        input = ""
        runtime?.evaluateJavascript("Archive.run(" + JSONObject.quote(id) + "," + JSONObject.quote(value) + ")", null)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val encoded = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.use { src ->
                        val out = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(32768)
                        while (true) {
                            val n = src.read(chunk)
                            if (n < 0) break
                            require(out.size() + n <= 4 * 1024 * 1024)
                            out.write(chunk, 0, n)
                        }
                        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    }
                }
            }.getOrNull()
            if (encoded == null) message = "选择的 PDF 无法读取或超过 4 MB" else run("pdf", encoded)
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val file = pending
        pending = ""
        if (uri != null && file.isNotEmpty()) scope.launch {
            message = runCatching {
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)!!.use { it.write(Base64.decode(file, Base64.DEFAULT)) } }
                "原件已保存"
            }.getOrDefault("无法保存原件")
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        scanning = it
        if (!it) message = "请允许使用相机，或在新设备输入独立密码"
    }
    if (scanning) Dialog({ scanning = false }) {
        Box(Modifier.fillMaxWidth().height(420.dp)) {
            CameraPreview(Modifier.fillMaxSize(), { scanning = false; run("scanned", it) }, {}, { scanning = false; message = it })
        }
    }
    BackHandler { onBack() }
    val port = remember(api) {
        ArchivePort { raw ->
            scope.launch(Dispatchers.Main) {
                val engine = runtime ?: return@launch
                try {
                    val packet = JSONObject(raw)
                    when (val method = packet.getString("method")) {
                        "view" -> state = packet.getJSONObject("data")
                        "save" -> { pending = packet.getString("data"); save.launch("学信报告.pdf") }
                        "store", "official" -> {
                            val endpoint = if (method == "store") "rpc/chsi_store" else "rpc/chsi_official"
                            val result = runCatching { api.post(endpoint, packet.getJSONObject("data").toString(),
                                timeoutMs = 40_000L, notifyTokenInvalid = false) }.getOrNull()
                            val reply = if (result is ApiResult.Success) runCatching { JSONObject(result.value).toString() }.getOrNull() else null
                            if (runtime === engine) engine.evaluateJavascript("Archive.reply(" + packet.getInt("id") + "," + reply + ")", null)
                        }
                    }
                } catch (_: Exception) { message = "档案操作未完成，请重试" }
            }
        }
    }
    Scaffold(topBar = { TopAppBar(title = { Text("学信网") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }) }) { inset ->
        Column(Modifier.padding(inset).fillMaxSize()) {
            // Local calculation only. User-facing controls and cards are Compose.
            AndroidView(modifier = Modifier.size(1.dp), factory = { ctx ->
                WebView(ctx).also { w ->
                    runtime = w
                    w.settings.apply {
                        javaScriptEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        blockNetworkLoads = true
                        domStorageEnabled = false
                    }
                    w.addJavascriptInterface(port, "ChsiPort")
                    w.webViewClient = object : android.webkit.WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true
                        override fun onPageFinished(view: WebView, url: String) {
                            if (runtime === view) view.evaluateJavascript("Archive.start()", null)
                        }
                    }
                    w.loadDataWithBaseURL("https://archive.invalid/", ctx.assets.open("chsi.html").bufferedReader().use { it.readText() }, "text/html", "UTF-8", null)
                }
            })
            val busy = state.optBoolean("busy")
            val notice = message.ifEmpty { state.optString("status") }
            if (notice.isNotBlank()) Text(notice, Modifier.padding(horizontal = 18.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.primary)
            val list = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(state.optJSONArray("blocks")?.optJSONObject(0)?.optString("title")) { list.scrollToItem(0) }
            LazyColumn(Modifier.fillMaxSize().imePadding(), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(state.optJSONArray("blocks")?.objects().orEmpty()) { card ->
                    val kind = card.optString("kind")
                    val colors = MaterialTheme.colorScheme
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor =
                        if (kind == "hero") colors.primaryContainer else colors.surfaceContainer)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(card.getString("title"), style = MaterialTheme.typography.titleMedium)
                            Text(card.getString("note"), style = MaterialTheme.typography.bodyMedium)
                            val image = card.optString("image")
                            if (image.isNotBlank()) {
                                val bitmap = remember(image) {
                                    val data = Base64.decode(image.substringAfter(','), Base64.DEFAULT)
                                    BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
                                }
                                bitmap?.let { Image(it, if (kind == "qr") "授权二维码" else "照片", Modifier.height(if (kind == "qr") 244.dp else 130.dp)) }
                            }
                            card.getJSONArray("lines").objects().forEach { line ->
                                HorizontalDivider()
                                Text((if (kind == "timeline") "●  " else "") + line.getString("label"), style = MaterialTheme.typography.labelMedium, color = colors.primary)
                                SelectionContainer { Text(line.getString("value")) }
                                if (line.optString("source").isNotEmpty()) Text(line.getString("source"), style = MaterialTheme.typography.bodySmall)
                            }
                            if (card.getString("input").isNotBlank()) OutlinedTextField(input, { input = it.take(128) },
                                Modifier.fillMaxWidth(), singleLine = true, label = { Text(card.getString("input")) },
                                visualTransformation = PasswordVisualTransformation())
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                card.getJSONArray("buttons").objects().forEachIndexed { i, action ->
                                    val id = action.getString("id")
                                    val click: () -> Unit = {
                                        when {
                                            id == "file" -> open.launch(arrayOf("application/pdf"))
                                            id == "scan" -> if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true else permission.launch(Manifest.permission.CAMERA)
                                            id.startsWith("link") -> {
                                                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(links[id.last().digitToInt()]))) }
                                                catch (_: Exception) { message = "未找到浏览器" }
                                            }
                                            else -> run(id, input)
                                        }
                                    }
                                    if (i == 0) Button(onClick = click, enabled = !busy) { Text(action.getString("label")) }
                                    else OutlinedButton(onClick = click, enabled = !busy) { Text(action.getString("label")) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    DisposableEffect(Unit) { onDispose {
        runtime?.apply { removeJavascriptInterface("ChsiPort"); stopLoading(); destroy() }
        runtime = null; pending = ""; input = ""; state = JSONObject()
    } }
}
