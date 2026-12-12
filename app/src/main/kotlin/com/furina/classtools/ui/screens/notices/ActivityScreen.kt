package com.furina.classtools.ui.screens.notices

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.furina.classtools.data.notices.NoticesRepository
import com.furina.classtools.data.session.Session
import com.furina.classtools.ui.components.ctTopBarRaw
import java.util.UUID
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private fun JSONArray?.objects() = (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }
private val deadlineFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))

@Composable
internal fun ActivityScreen(session: Session, repository: NoticesRepository, target: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var response by remember(session.sid) { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var web by remember { mutableStateOf<String?>(null) }
    if (web != null) {
        NoticeManagementScreen(session, web) { web = null }
        return
    }
    BackHandler(onBack = onBack)
    suspend fun request(p: JSONObject): JSONObject {
        val raw = repository.activity(JSONObject().put("p", p).toString()) ?: error("服务暂不可用，请稍后刷新")
        val data = JSONObject(raw)
        check(data.optBoolean("ok")) { data.optString("reason", "请重新登录") }
        return data
    }
    fun send(a: JSONObject? = null, answer: JSONObject? = null) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                if (a != null) request(JSONObject()
                    .put("op", if (answer == null) "withdraw" else "submit")
                    .put("requestId", UUID.randomUUID().toString())
                    .put("interactionId", a.getString("interactionId"))
                    .put("revision", a.getLong("revision"))
                    .put("mineRevision", a.optJSONObject("mine")?.optLong("revision") ?: 0L)
                    .put("answer", answer))
                response = request(JSONObject().put("op", "list"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = if (e is IllegalStateException) e.message.orEmpty() else "加载失败，请刷新"
            } finally { busy = false }
        }
    }
    LaunchedEffect(session.sid, web) { send() }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ctTopBarRaw(title = "通知与活动", onBack = onBack)
        Row {
            TextButton(onClick = { send() }, enabled = !busy) { Text("刷新") }
            TextButton(onClick = { web = target }) { Text("网页办理与管理") }
            TextButton(onClick = { uri.openUri("https://tool.furina.fun/?ntv2=" + Uri.encode(target)) }) { Text("浏览器导出") }
        }
        if (busy) LinearProgressIndicator()
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        val data = response ?: return@Column
        val aliases = data.optJSONArray("aliases").objects().filter { it.optString("old") == target }.map { it.optString("id") }
        val actions = data.optJSONArray("actions").objects().filter {
            target == "home" || it.optString("interactionId") == target || it.optString("noticeId") == target || it.optString("interactionId") in aliases
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (actions.isEmpty()) Text("暂无可办理的活动")
            actions.forEach { a ->
                key(a.getString("interactionId"), data.optLong("now")) {
                    ActivityCard(a, data.optLong("now"), busy, { web = a.getString("interactionId") }) { send(a, it) }
                }
            }
        }
    }
}

@Composable
private fun ActivityCard(a: JSONObject, now: Long, busy: Boolean, onWeb: () -> Unit, send: (JSONObject?) -> Unit) {
    val spec = a.optJSONObject("spec") ?: JSONObject()
    val kind = a.optString("kind")
    val mine = a.optJSONObject("mine")
    val old = mine?.optJSONObject("answer")
    val status = when (mine?.optString("status")) {
        "self" -> "本人已完成"
        "verified" -> "管理员已核实"
        "submitted" -> "已提交"
        "withdrawn" -> "已撤回"
        else -> "未办理"
    }
    val live = status != "已撤回" && status != "未办理"
    val fields = spec.optJSONArray("fields").objects()
    val allowed = a.optBoolean("canJoin") && now < a.optLong("deadline") && now >= spec.optLong("opens")
    val editable = allowed && !busy && !a.optBoolean("paused")
    val known = a.optInt("version") == 1 && kind in listOf("receipt","signup","form","external") &&
        spec.has("fields") && fields.all { it.optInt("version", 1) == 1 && it.optString("type") in listOf("text","choice","number","date") }
    val uri = LocalUriHandler.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(a.optString("title"), style = MaterialTheme.typography.titleMedium)
            val mode = if (a.optBoolean("required")) "本人必办" else when(a.optString("requirement")) {
                "optional" -> "自愿参加"
                "targeted" -> "无需办理"
                else -> "待确认"
            }
            Text("$mode · $status")
            Text(deadlineFormat.format(Instant.ofEpochMilli(a.optLong("deadline"))) + " 截止" +
                if (a.optBoolean("paused")) " · 暂停" else "")
            if (known) {
                var slot by remember { mutableStateOf(old?.optString("slot").orEmpty()) }
                val answers = remember { mutableStateMapOf<String, String>() }
                if (kind == "external" && spec.optString("url").startsWith("https://")) {
                    TextButton(onClick = { uri.openUri(spec.getString("url")) }) { Text("打开外部办理链接") }
                }
                spec.optJSONArray("slots").objects().forEach { s ->
                    val id = s.getString("id")
                    val left = s.optInt("limit") - (a.optJSONObject("counts")?.optInt(id) ?: 0)
                    TextButton(onClick = { slot = id }, enabled = editable) {
                        Text((if (slot == id) "✓ " else "") + s.optString("label") + " · 余 $left")
                    }
                }
                fields.forEach { f ->
                    val id = f.getString("id")
                    val current = answers[id] ?: old?.optJSONObject("fields")?.optString(id).orEmpty()
                    val label = f.optString("label") + if (f.optBoolean("required")) " *" else ""
                    val options = f.optJSONArray("options")
                    if (f.optString("type") == "choice" && options != null) {
                        Text(label)
                        repeat(options.length()) { i ->
                            val choice = options.optString(i)
                            TextButton(enabled = editable, onClick = { answers[id] = choice }) {
                                Text((if (choice == current) "✓ " else "") + choice)
                            }
                        }
                    } else OutlinedTextField(current, { answers[id] = it }, label = { Text(label) }, enabled = editable)
                }
                Row {
                    if (editable && (!live || kind == "signup" || fields.isNotEmpty())) Button(onClick = {
                        val values = JSONObject()
                        fields.forEach { f ->
                            val id = f.getString("id")
                            values.put(id, answers[id] ?: old?.optJSONObject("fields")?.optString(id).orEmpty())
                        }
                        send(JSONObject().put("fields", values).put("slot", slot))
                    }) { Text(if (kind == "external") "本人已完成" else if (live) "保存修改" else "确认提交") }
                    if (live && allowed) TextButton(enabled = !busy, onClick = { send(null) }) { Text("撤回") }
                }
            }
            TextButton(onClick = onWeb) { Text(if (known) "查看与管理" else "转至新版网页办理") }
        }
    }
}
