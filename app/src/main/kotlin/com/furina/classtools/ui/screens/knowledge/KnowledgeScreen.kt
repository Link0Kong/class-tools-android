package com.furina.classtools.ui.screens.knowledge

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.furina.classtools.data.knowledge.*
import com.furina.classtools.data.session.Session
import com.furina.classtools.ui.components.CtTopBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun KnowledgeScreen(session: Session, onBack: () -> Unit, initialLink: String? = null) {
    key(session.sid, session.token) {
        val repo = remember { KnowledgeRepository() }
        var reader by rememberSaveable(initialLink) { mutableStateOf(initialLink?.let(KnowledgeLinks::fromShare)) }
        var query by rememberSaveable { mutableStateOf("") }
        var view by rememberSaveable { mutableStateOf("latest") }
        var offset by rememberSaveable { mutableIntStateOf(0) }
        var refresh by remember { mutableIntStateOf(0) }
        var rows by remember { mutableStateOf<List<KnowledgeItem>>(emptyList()) }
        var total by remember { mutableIntStateOf(0) }
        var canCreate by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        var loading by remember { mutableStateOf(false) }
        if (reader != null) {
            KnowledgeWeb(session, reader!!) { reader = null; refresh++ }
        } else {
            LaunchedEffect(refresh) {
                canCreate = !session.debug && try { repo.canCreate(session.token) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            }
            LaunchedEffect(query, view, offset, refresh) {
                rows = emptyList(); total = 0; error = ""; loading = true
                try {
                    check(!session.debug) { "请使用已验证的班级账号打开知识广场" }
                    if (query.isNotBlank()) delay(300)
                    val page = repo.list(query, view, offset, session.token)
                    rows = page.items; total = page.total
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.localizedMessage ?: "连接失败，请重试" }
                finally { loading = false }
            }
            Column(Modifier.fillMaxSize()) {
                CtTopBar("知识工坊", onBack = onBack, actions = {
                    if (canCreate) TextButton(onClick = { reader = KnowledgeLinks.reader(studio = true) }) { Text("创作") }
                })
                OutlinedTextField(query, { query = it; offset = 0 }, label = { Text("搜索知识文章") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("latest" to "最新", "recommended" to "推荐", "popular" to "热门", "bookmarks" to "收藏", "history" to "最近阅读")
                        .forEach { (id, label) -> FilterChip(view == id, { view = id; offset = 0 }, { Text(label) }) }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error.isNotBlank()) {
                    Text(error, Modifier.padding(16.dp))
                    TextButton({ refresh++ }) { Text("重新加载") }
                } else if (!loading && rows.isEmpty()) Text("没有找到文章", Modifier.padding(16.dp))
                val listState = rememberLazyListState()
                val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
                LazyColumn(Modifier.weight(1f), state = listState) {
                    items(rows, key = { it.id }) { row ->
                        val visible by remember(row.id, listState) { derivedStateOf {
                            listState.layoutInfo.visibleItemsInfo.any { it.key == row.id }
                        } }
                        Row(Modifier.fillMaxWidth().clickable { reader = KnowledgeLinks.reader(row.id) }.padding(16.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(row.title, style = MaterialTheme.typography.titleMedium)
                                if (row.summary.isNotBlank()) Text(row.summary, style = MaterialTheme.typography.bodyMedium)
                                Text(listOf(row.author, row.category).filter(String::isNotBlank).joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium)
                            }
                            if (row.cover.isNotBlank() && visible && lifecycleState.isAtLeast(Lifecycle.State.RESUMED))
                                KnowledgeCover(row, session.token, repo) { refresh++ }
                        }
                        HorizontalDivider()
                    }
                }
                if (offset > 0 || total > 30) Row {
                    TextButton({ offset = (offset - 30).coerceAtLeast(0) }, enabled = offset > 0) { Text("上一页") }
                    TextButton({ offset += 30 }, enabled = offset + 30 < total) { Text("下一页") }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun KnowledgeWeb(session: Session, address: String, close: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scale = LocalDensity.current.fontScale
    val payload = JSONObject().put("type", "ct-native-session")
        .put("session", JSONObject().put("sid", session.sid).put("token", session.token))
        .put("theme", if (colors.background.luminance() < 0.5) "dark" else "light")
        .put("accent", "#%06x".format(colors.primary.toArgb() and 0xffffff)).put("fontScale", scale).toString()
    val currentPayload by rememberUpdatedState(payload)
    var web by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var scroll by rememberSaveable(address) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val repository = remember { KnowledgeRepository() }
    val downloads = remember { KnowledgeDownloads { message ->
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
    } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        scope.launch { downloads.save(context.contentResolver, uri) }
    }
    var upload by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    var multiple by remember { mutableStateOf(false) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        upload?.onReceiveValue(if (multiple) uris.toTypedArray() else uris.take(1).toTypedArray()); upload = null
    }
    DisposableEffect(downloads) { onDispose { downloads.cancel(); upload?.onReceiveValue(null); upload = null } }
    val goBack = { if (web?.canGoBack() == true) web?.goBack() else close(); Unit }
    BackHandler(onBack = goBack)
    Column(Modifier.fillMaxSize()) {
        CtTopBar("知识工坊", onBack = goBack, actions = {
            val shareUrl = web?.url?.let(KnowledgeLinks::fromShare)
            if (shareUrl != null) TextButton({
                scope.launch {
                    try {
                        val link = repository.shareLink(shareUrl, session.token)
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, link), "分享知识文章"))
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { android.widget.Toast.makeText(context, "无法获取可访问的分享链接", android.widget.Toast.LENGTH_SHORT).show() }
                }
            }) { Text("分享") }
        })
        if (!ready && !failed) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) TextButton({ failed = false; web?.reload() }) { Text("加载失败，点此重试") }
        AndroidView(factory = { host ->
            WebView(host).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.setGeolocationEnabled(false)
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                settings.mediaPlaybackRequiresUserGesture = true
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                webChromeClient = object : WebChromeClient() {
                    override fun onPermissionRequest(request: PermissionRequest) = request.deny()
                    override fun onShowFileChooser(view: WebView, result: ValueCallback<Array<Uri>>,
                                                   params: FileChooserParams): Boolean {
                        if (!KnowledgeLinks.isStudioPage(view.url.orEmpty())) return false
                        upload?.onReceiveValue(null); upload = result
                        multiple = params.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                        // Explicitly selected SAF documents may include .kmd without a registered MIME type.
                        choose.launch(arrayOf("*/*"))
                        return true
                    }
                }
                setDownloadListener { url, _, disposition, mime, _ ->
                    val fileName = URLUtil.guessFileName("export", disposition, mime).take(120)
                    downloads.receive(this, url) { save.launch(fileName) }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url
                        if (request.isForMainFrame && KnowledgeLinks.isStudioPage(url.toString())) return false
                        if (request.isForMainFrame && request.hasGesture() && url.scheme == "https") {
                            runCatching { host.startActivity(Intent(Intent.ACTION_VIEW, url)) }
                        }
                        return true
                    }
                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) { ready = false; failed = false }
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) failed = true
                    }
                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                        if (request.isForMainFrame) failed = true
                    }
                    override fun onPageFinished(view: WebView, url: String) {
                        if (url != view.url || !KnowledgeLinks.isStudioPage(url) || failed) return
                        view.postWebMessage(WebMessage(currentPayload), Uri.parse(KnowledgeLinks.ORIGIN))
                        val savedY = scroll
                        if (savedY > 0) view.post { view.scrollTo(0, savedY) }
                        ready = true
                    }
                }
                setOnScrollChangeListener { _, _, y, _, _ -> if (ready) scroll = y }
                web = this; loadUrl(address)
            }
        }, modifier = Modifier.fillMaxSize(), onRelease = { it.stopLoading(); it.destroy(); web = null })
        LaunchedEffect(payload) {
            web?.takeIf { ready && !failed && KnowledgeLinks.isStudioPage(it.url.orEmpty()) }?.postWebMessage(
                WebMessage(payload), Uri.parse(KnowledgeLinks.ORIGIN))
        }
    }
}
