package com.furina.classtools.ui.screens.draw

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.furina.classtools.AppContainer
import com.furina.classtools.BuildConfig
import com.furina.classtools.data.network.ApiResult
import com.furina.classtools.features.draw.*
import com.furina.classtools.features.export.ExportCardFiles
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

internal fun drawLabels(text: String): Map<Int, String> {
    var next = 1
    val map = linkedMapOf<Int, String>()
    for (s in text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }) {
        val match = Regex("""^(\d{1,5})(?:\s+|[.,，:：、=\-]\s*)(.+)$""").matchEntire(s)
        val n = match?.groupValues?.get(1)?.toInt() ?: next
        val name = (match?.groupValues?.get(2) ?: s).trim()
        require(name.codePointCount(0, name.length) in 1..40 && n <= 99999)
        map[n] = name
        next = maxOf(next, n + 1)
    }
    require(map.size <= 300)
    return map
}

internal fun panelOptions(action: String, config: DrawConfig, title: String, labels: Map<Int,String>,
                          seats: List<Int>, result: DrawResult? = null, receipt: DrawReceipt? = null): String {
    val params = JSONObject().put("range", JSONArray(listOf(config.lowerBound, config.upperBound)))
        .put("title", title).put("count", config.count).put("dup", config.allowDuplicates)
        .put("excl", JSONArray(DrawValidator.parseExcluded(config.excludedText).numbers.sorted()))
        .put("rosterN", if (config.poolSource == DrawPoolSource.ROSTER) seats.size else 0)
    val data = JSONObject().put("action", action)
    if (result == null) {
        data.put("draft", JSONObject().put("params", params).put("pool", JSONArray(seats))
            .put("labels", JSONArray(labels.map { JSONObject().put("n", it.key).put("nm", it.value) })))
    } else {
        val rev = result.proof?.events?.size ?: 0
        val ack = receipt?.takeIf { android.net.Uri.parse(BuildConfig.REST_BASE_URL).path?.trimEnd('/') == "/v1/rdb/rest" }
        data.put("data", params.put("id", ack?.id ?: result.proof?.id ?: "DRAW")
            .put("at", ack?.at ?: result.proof?.at ?: System.currentTimeMillis())
            .put("total", result.pool.size).put("hash", ack?.hash.orEmpty()).put("rev", rev)
            .put("url", ack?.let { "https://tool.furina.fun/l/draw/"+it.id+"?rev="+rev }.orEmpty())
            .put("items", JSONArray(result.entries.map { JSONObject().put("n",it.number).put("nm",labels[it.number].orEmpty()) })))
    }
    return data.toString()
}

private val allowedRpc = setOf("draw_schedule_list","draw_schedule_get","draw_schedule_create","draw_schedule_cancel","draw_record_list")

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun DrawPanel(container: AppContainer, options: String, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val owner = remember { container.currentSession }
    var view by remember { mutableStateOf<WebView?>(null) }
    BackHandler { view?.evaluateJavascript("window.DrawHost?.back()",null) ?: Unit }
    AndroidView(modifier = Modifier.fillMaxSize().systemBarsPadding().imePadding(), factory = { context ->
        WebView(context).apply {
            view = this
            val browser = this
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.blockNetworkLoads = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun onPageFinished(view: WebView, url: String) {
                    view.evaluateJavascript("window.DrawHost.start($options)",null)
                }
            }
            addJavascriptInterface(object {
                @JavascriptInterface fun send(raw: String) {
                    scope.launch {
                        if (owner == null || container.currentSession != owner || view !== browser) return@launch
                        val req = runCatching { JSONObject(raw) }.getOrNull() ?: return@launch
                        val seq = req.optInt("id")
                        val reply = runCatching {
                            val body = req.getJSONObject("params")
                            when (val method = req.getString("method")) {
                                "close" -> { close(); return@launch }
                                "copy" -> {
                                    context.getSystemService(ClipboardManager::class.java)
                                        .setPrimaryClip(ClipData.newPlainText("抽签", body.getString("text")))
                                    "{}"
                                }
                                "save" -> {
                                    val file = body.getString("file").substringAfterLast('/').substringAfterLast('\\')
                                    require(file.endsWith(".png"))
                                    val intent = withContext(Dispatchers.IO) {
                                        val bytes = Base64.decode(body.getString("image"),Base64.DEFAULT)
                                        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size))
                                        try {
                                            if (ExportCardFiles.saveToGallery(context,bitmap,file) == null)
                                                requireNotNull(ExportCardFiles.shareIntent(context,bitmap,file)) else null
                                        } finally { bitmap.recycle() }
                                    }
                                    if (intent != null) context.startActivity(Intent.createChooser(intent, "保存抽签结果"))
                                    "{}"
                                }
                                in allowedRpc -> {
                                    require(!owner.debug)
                                    val res = container.apiClient.post("rpc/$method",body.toString())
                                    JSONObject((res as ApiResult.Success).value).toString()
                                }
                                else -> error("unsupported")
                            }
                        }.getOrElse { """{"error":"操作未完成，请检查网络或相册权限"}""" }
                        if (view === browser && container.currentSession == owner)
                            browser.evaluateJavascript("window.DrawHost.reply($seq,$reply)",null)
                    }
                }
            }, "DrawNative")
            loadDataWithBaseURL("https://draw.local.invalid/",context.assets.open("draw.html").bufferedReader().use { it.readText() },"text/html","UTF-8",null)
        }
    }, onRelease = { view = null; it.removeJavascriptInterface("DrawNative");it.destroy() })
}
