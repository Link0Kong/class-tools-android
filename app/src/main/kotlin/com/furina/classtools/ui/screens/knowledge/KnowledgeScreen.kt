package com.furina.classtools.ui.screens.knowledge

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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.furina.classtools.data.knowledge.*
import com.furina.classtools.data.session.Session
import com.furina.classtools.ui.components.CtTopBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun KnowledgeScreen(
    session: Session,
    onBack: () -> Unit,
    initialLink: String? = null,
    repository: KnowledgeRepository? = null,
) {
    key(session.sid, session.token) {
        val repo = remember { repository ?: KnowledgeRepository() }
        var reader by rememberSaveable(initialLink) { mutableStateOf(initialLink?.let(KnowledgeLinks::fromShare)) }
        var query by rememberSaveable { mutableStateOf("") }
        var filterOpen by rememberSaveable { mutableStateOf(false) }
        var category by rememberSaveable { mutableStateOf("") }
        var collection by rememberSaveable { mutableStateOf("") }
        var tag by rememberSaveable { mutableStateOf("") }
        var listGeneration by remember { mutableIntStateOf(0) }
        var loaded by remember { mutableStateOf<List<Any>?>(null) }
        var resume by remember { mutableStateOf<KnowledgeItem?>(null) }
        var view by rememberSaveable { mutableStateOf("for_you") }
        // null = 能力尚未确认。旧版知识服务没有 /feed，确认后回退到普通列表。
        var feedEnabled by remember { mutableStateOf<Boolean?>(null) }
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

        val criteria = listOf(query, view, category, collection, tag, refresh)
        if (reader != null) {
            NativeKnowledgeReader(session, reader!!) { reader = null }
        } else {
            LaunchedEffect(session.sid, session.token) {
                if (feedEnabled != null) return@LaunchedEffect
                feedEnabled = if (session.debug) false else try {
                    repo.profile(token).feedEnabled
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // 服务尚未升级或暂时不可用：按未启用推荐处理，普通列表仍可读取。
                    false
                }
            }
            LaunchedEffect(refresh, feedEnabled) {
                if (!session.debug && feedEnabled != null) {
                    try {
                        resume = repo.list("", "history", 0, token).items.firstOrNull { it.progress > 0 && it.progress < 1 }
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { resume = null }
                }
            }
            LaunchedEffect(criteria, feedEnabled) {
                val feed = feedEnabled ?: return@LaunchedEffect
                if (view == "for_you" && !feed) {
                    view = "latest"
                    return@LaunchedEffect
                }
                if (loaded == criteria && !loading) return@LaunchedEffect
                listGeneration++
                loadingMore = false
                val keepRows = refreshing && rows.isNotEmpty()
                if (!keepRows) {
                    rows = emptyList()
                    listState.requestScrollToItem(0)
                }
                total = 0
                error = ""
                moreError = ""
                loading = true
                try {
                    check(!session.debug) { "请使用已验证的班级账号打开知识广场" }
                    if (listOf(query, category, collection, tag).any { it.isNotBlank() }) delay(300)
                    val page = repo.list(query, view, 0, token, null, category, collection, tag)
                    loaded = criteria
                    rows = page.items
                    cursor = page.nextCursor
                    total = if (view == "for_you" && cursor == null) rows.size else page.total
                    loading = false
                    refreshing = false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: KnowledgeHttpException) {
                    val fallback = knowledgeFallbackView(view, e)
                    if (fallback != null) {
                        // 旧版服务没有推荐接口：静默切到普通列表，不把 404 显示给读者。
                        feedEnabled = false
                        view = fallback
                    } else {
                        error = e.localizedMessage ?: "连接失败，请重试"
                        loading = false
                        refreshing = false
                    }
                } catch (e: Exception) {
                    error = e.localizedMessage ?: "连接失败，请重试"
                    loading = false
                    refreshing = false
                }
            }
            fun loadMore() {
                if (loading || refreshing || loadingMore || rows.size >= total) return
                val generation = listGeneration
                val at = rows.size
                val requestQuery = query
                val requestView = view
                loadingMore = true
                moreError = ""
                scope.launch {
                    try {
                        val page = repo.list(requestQuery, requestView, at, token, cursor, category, collection, tag)
                        if (listGeneration == generation && requestQuery == query && requestView == view) {
                            rows = (rows + page.items).distinctBy { it.id }
                            cursor = page.nextCursor
                            total = if (view == "for_you" && cursor == null) rows.size else page.total
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (generation == listGeneration) {
                            if (e is KnowledgeHttpException && e.status == 409) refresh++
                            else moreError = e.localizedMessage ?: "加载更多失败"
                        }
                    } finally {
                        if (generation == listGeneration) loadingMore = false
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
                    // 阅读偏好与实验记录随推荐能力一起上线；旧版服务没有这些路由。
                    if (feedEnabled == true) {
                        TextButton(onClick = { reader = KnowledgeLinks.reader(section = "preferences") }) { Text("阅读偏好") }
                        TextButton(onClick = { reader = KnowledgeLinks.reader(section = "notes") }) { Text("实验记录") }
                    }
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
                if (filterOpen) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(category, { category = it }, Modifier.weight(1f), label = { Text("学科") }, singleLine = true)
                        OutlinedTextField(collection, { collection = it }, Modifier.weight(1f), label = { Text("专栏") }, singleLine = true)
                        OutlinedTextField(tag, { tag = it }, Modifier.weight(1f), label = { Text("标签") }, singleLine = true)
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        FilterChip(filterOpen || category.isNotBlank() || collection.isNotBlank() || tag.isNotBlank(),
                            { filterOpen = !filterOpen }, label = { Text("筛选") })
                    }
                    items(
                        knowledgeViews(feedEnabled),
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
                            if (view != "history" && listOf(query, category, collection, tag).all { it.isBlank() }) {
                                resume?.let { last ->
                                    item(key = "resume/" + last.id) {
                                        TextButton(onClick = { reader = KnowledgeLinks.reader(last.id) }) {
                                            Text("继续阅读 · " + last.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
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
                if(row.category.isNotBlank()) Text(row.category,style=MaterialTheme.typography.labelMedium,
                    color=MaterialTheme.colorScheme.primary)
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
                    listOf(row.author, if (row.progress > 0) "已读 "+(row.progress*100).toInt()+"%" else "").filter(String::isNotBlank).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (row.progress>0) LinearProgressIndicator(
                    progress={row.progress.toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
            }
            if (row.cover.isNotBlank() && visible) {
                KnowledgeCover(
                    item = row,
                    token = token,
                    repository = repo,
                    reload = onCoverError,
                    modifier = Modifier
                        .size(108.dp, 88.dp)
                        .clip(RoundedCornerShape(16.dp)),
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
