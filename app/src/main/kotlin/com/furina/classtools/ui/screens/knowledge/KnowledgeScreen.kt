package com.furina.classtools.ui.screens.knowledge

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.furina.classtools.data.knowledge.*
import com.furina.classtools.data.session.Session
import com.furina.classtools.ui.components.CtTopBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun KnowledgeScreen(session: Session, onBack: () -> Unit, initialLink: String? = null) {
    key(session.sid, session.token) {
        val repo = remember { KnowledgeRepository() }
        var reader by rememberSaveable(initialLink) { mutableStateOf(initialLink?.let(KnowledgeLinks::fromShare)) }
        var query by rememberSaveable { mutableStateOf("") }
        var view by rememberSaveable { mutableStateOf("for_you") }
        var refresh by remember { mutableIntStateOf(0) }
        var rows by remember { mutableStateOf<List<KnowledgeItem>>(emptyList()) }
        var total by remember { mutableIntStateOf(0) }
        var cursor by remember { mutableStateOf<String?>(null) }
        var dismissed by remember { mutableStateOf<KnowledgeItem?>(null) }
        var error by remember { mutableStateOf("") }
        var moreError by remember { mutableStateOf("") }
        var loading by remember { mutableStateOf(true) }
        var refreshing by remember { mutableStateOf(false) }
        var loadingMore by remember { mutableStateOf(false) }
        val listState = rememberLazyListState()
        val scope = rememberCoroutineScope()
        val token = session.token

        if (reader != null) {
            KnowledgeWeb(session, reader!!) { reader = null; refresh++ }
        } else {
            LaunchedEffect(query, view, refresh) {
                val keepRows = refreshing && rows.isNotEmpty()
                if (!keepRows) rows = emptyList()
                total = 0
                error = ""
                moreError = ""
                loading = true
                try {
                    check(!session.debug) { "请使用已验证的班级账号打开知识广场" }
                    if (query.isNotBlank()) delay(300)
                    val page = repo.list(query, view, 0, token)
                    rows = page.items
                    cursor = page.nextCursor
                    total = if (view == "for_you" && cursor == null) rows.size else page.total
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.localizedMessage ?: "连接失败，请重试"
                } finally {
                    loading = false
                    refreshing = false
                }
            }
            LaunchedEffect(query, view) { listState.scrollToItem(0) }
            fun loadMore() {
                if (loading || refreshing || loadingMore || rows.size >= total) return
                val at = rows.size
                val requestQuery = query
                val requestView = view
                loadingMore = true
                moreError = ""
                scope.launch {
                    try {
                        val page = repo.list(requestQuery, requestView, at, token, cursor)
                        if (requestQuery == query && requestView == view) {
                            rows = (rows + page.items).distinctBy { it.id }
                            cursor = page.nextCursor
                            total = if (view == "for_you" && cursor == null) rows.size else page.total
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        moreError = e.localizedMessage ?: "加载更多失败"
                    } finally {
                        loadingMore = false
                    }
                }
            }
            LaunchedEffect(listState, rows.size, total, loading, loadingMore) {
                if (loading || loadingMore || rows.isEmpty() || rows.size >= total) return@LaunchedEffect
                snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                    .distinctUntilChanged()
                    .collect { last -> if (last >= rows.size - 3) loadMore() }
            }

            Column(Modifier.fillMaxSize()) {
                CtTopBar("知识工坊", onBack = onBack, actions = {
                    TextButton(onClick = { reader = KnowledgeLinks.reader(section = "preferences") }) { Text("阅读偏好") }
                    TextButton(onClick = { reader = KnowledgeLinks.reader(section = "notes") }) { Text("实验记录") }
                })
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索知识文章") },
                    placeholder = { Text("标题、作者或正文") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除搜索")
                            }
                        }
                    },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(
                        listOf(
                            "for_you" to "为你推荐",
                            "latest" to "最新",
                            "recommended" to "编辑精选",
                            "popular" to "热门",
                            "bookmarks" to "收藏",
                            "history" to "最近阅读",
                        ),
                        key = { it.first },
                    ) { (id, label) ->
                        FilterChip(
                            selected = view == id,
                            onClick = { view = id },
                            label = { Text(label) },
                        )
                    }
                }
                dismissed?.let { previous ->
                    TextButton(onClick = { scope.launch {
                        try { repo.dismiss(previous.id, false, token); dismissed = null; refresh++ }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.localizedMessage.orEmpty() }
                    } }) { Text("撤销减少推荐") }
                }
                if (error.isNotBlank() && rows.isNotEmpty()) {
                    Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                when {
                    loading && rows.isEmpty() -> KnowledgeSkeleton(Modifier.weight(1f))
                    error.isNotBlank() && rows.isEmpty() -> KnowledgeMessage(
                        title = error,
                        action = "重新加载",
                        onAction = { refresh++ },
                        modifier = Modifier.weight(1f),
                    )
                    rows.isEmpty() -> KnowledgeMessage(
                        title = "没有找到相关文章",
                        detail = "换个关键词，或切换到其他栏目看看。",
                        action = "刷新",
                        onAction = { refresh++ },
                        modifier = Modifier.weight(1f),
                    )
                    else -> PullToRefreshBox(
                        isRefreshing = refreshing,
                        onRefresh = { refreshing = true; refresh++ },
                        modifier = Modifier.weight(1f),
                    ) {
                        val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(rows, key = { it.id }) { row ->
                                val visible by remember(row.id, listState) {
                                    derivedStateOf {
                                        listState.layoutInfo.visibleItemsInfo.any { it.key == row.id }
                                    }
                                }
                                KnowledgeCard(
                                    row = row,
                                    visible = visible && lifecycleState.isAtLeast(Lifecycle.State.RESUMED),
                                    token = token,
                                    repo = repo,
                                    onOpen = { reader = KnowledgeLinks.reader(row.id) },
                                    onCoverError = { refresh++ },
                                    onDismiss = { scope.launch {
                                        try { repo.dismiss(row.id, true, token); dismissed = row; refresh++ }
                                        catch (e: CancellationException) { throw e }
                                        catch (e: Exception) { error = e.localizedMessage.orEmpty() }
                                    } },
                                )
                            }
                            item(key = "footer") {
                                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                    if (loadingMore) {
                                        Row(
                                            Modifier.padding(vertical = 16.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                            Text("正在加载更多", style = MaterialTheme.typography.bodySmall)
                                        }
                                    } else if (moreError.isNotBlank()) {
                                        Text(moreError, color = MaterialTheme.colorScheme.error)
                                        TextButton({ loadMore() }) { Text("重试") }
                                    } else if (rows.size < total) {
                                        TextButton({ loadMore() }) { Text("加载更多") }
                                    } else {
                                        Text(
                                            "已显示全部 $total 篇",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(vertical = 18.dp),
                                        )
                                    }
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
private fun KnowledgeCard(
    row: KnowledgeItem,
    visible: Boolean,
    token: String,
    repo: KnowledgeRepository,
    onOpen: () -> Unit,
    onCoverError: () -> Unit,
    onDismiss: () -> Unit,
) {
    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    row.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.reason.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(row.reason, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = onDismiss) { Text("减少推荐") }
                    }
                }
                if (row.summary.isNotBlank()) {
                    Text(
                        row.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    listOf(row.author, row.category).filter(String::isNotBlank).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (row.cover.isNotBlank() && visible) {
                KnowledgeCover(
                    item = row,
                    token = token,
                    repository = repo,
                    reload = onCoverError,
                    modifier = Modifier
                        .size(104.dp, 58.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
            }
        }
    }
}

@Composable
private fun KnowledgeSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(4) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.fillMaxWidth(0.72f).height(18.dp).clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant))
                        Box(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant))
                        Box(Modifier.fillMaxWidth(0.42f).height(10.dp).clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant))
                    }
                    Box(Modifier.size(104.dp, 58.dp).clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant))
                }
            }
        }
    }
}

@Composable
private fun KnowledgeMessage(
    title: String,
    detail: String = "",
    action: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Rounded.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(34.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (detail.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onAction) { Text(action) }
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
                settings.setSupportMultipleWindows(false)
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                settings.mediaPlaybackRequiresUserGesture = true
                setBackgroundColor(colors.background.toArgb())
                isVerticalScrollBarEnabled = false
                overScrollMode = android.view.View.OVER_SCROLL_NEVER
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
