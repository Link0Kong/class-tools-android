package com.furina.classtools.ui.screens.jw

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.furina.classtools.data.jw.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalContext
import android.app.DatePickerDialog
import java.time.LocalDate
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
fun JwDashboardScreen(sid: String, repo: JwDashboardRepository, onBack: () -> Unit, onTimetable: () -> Unit) {
    key(sid) { Dashboard(sid, repo, onBack, onTimetable) }
}

private data class Filters(val term: String, val day: Int, val week: Int, val text: String)

@Composable
private fun Dashboard(sid: String, repo: JwDashboardRepository, onBack: () -> Unit, onTimetable: () -> Unit) {
    var official by remember { mutableStateOf(false) }
    if (official) {
        JwEntryScreen(sid = sid, onBack = { official = false })
        return
    }
    val context = LocalContext.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf(listOf<String>()) }
    var date by remember { mutableStateOf(LocalDate.now(jwSchoolZone)) }
    var first by remember { mutableStateOf("1") }
    var last by remember { mutableStateOf("2") }
    var week by remember { mutableIntStateOf(0) }
    val filters = remember { mutableMapOf<String, Filters>() }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<JwReport?>(null) }
    var index by remember { mutableIntStateOf(-1) }
    var term by remember { mutableStateOf("") }
    var day by remember { mutableIntStateOf(0) }
    val days = listOf("全部星期", "周一", "周二", "周三", "周四", "周五", "周六", "周日")
    var filter by remember { mutableStateOf("") }
    val part = report?.sections?.getOrNull(index)
    fun select(next: Int) {
        if (part != null && part.id != "rooms") filters[part.id] = Filters(term, day, week, filter)
        index = next
        val target = report?.sections?.getOrNull(next)
        val kept = filters[target?.id]
        term = kept?.term?.takeIf { t -> target?.views?.any { it.term == t } == true }.orEmpty()
        day = kept?.day ?: 0
        week = kept?.week?.takeIf { w -> target?.items?.any { (term.isEmpty() || it.term == term) && w in it.weeks } == true } ?: 0
        filter = kept?.text.orEmpty()
    }
    fun clearRoom() {
        if (report?.sections?.any { it.id == "rooms" } == true) {
            report = mergeJw(report, null, JwScope(listOf("rooms")))
            select(-1)
        }
    }
    val request = when (mode) {
        1 -> JwScope(picked)
        2 -> JwScope(listOf("rooms"), date.toString(), first.toIntOrNull() ?: 0, last.toIntOrNull() ?: 0)
        else -> null
    }
    BackHandler(enabled = part != null) { select(-1) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = { if (part != null) select(-1) else onBack() }) { Text("返回") }
                Text("我的教务", style = MaterialTheme.typography.headlineSmall)
            }
        }
        item { Text("每小时最多 3 次，多选合查只计 1 次。离开后清除本页记录。", style = MaterialTheme.typography.bodyMedium) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("一键查全", "按需查询", "空教室").forEachIndexed { i, text ->
                    FilterChip(selected = mode == i, enabled = !busy, onClick = { clearRoom(); mode = i }, label = { Text(text) })
                }
            }
        }
        if (mode == 1) items(jwChoices(report).chunked(2)) { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (id, title) ->
                    FilterChip(selected = id in picked, enabled = !busy, modifier = Modifier.weight(1f),
                        onClick = { picked = if (id in picked) picked - id else picked + id },
                        label = { Text(if (id in picked) "✓ $title" else title) })
                }
            }
        }
        if (mode == 2) item {
            OutlinedButton(enabled = !busy, onClick = {
                DatePickerDialog(context, { _, y, m, d -> clearRoom(); date = LocalDate.of(y, m+1, d) },
                    date.year, date.monthValue - 1, date.dayOfMonth).show()
            }) { Text("日期  $date") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(first, { clearRoom(); first = it.filter(Char::isDigit).take(2) }, label = { Text("起始节次") },
                    enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(last, { clearRoom(); last = it.filter(Char::isDigit).take(2) }, label = { Text("结束节次") },
                    enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
            }
            Text("仅展示校方明确确认整个时段均空闲的教室。", style = MaterialTheme.typography.bodySmall)
            if (request?.valid() == false) Text("请按顺序输入 1 至 24 的节次", color = MaterialTheme.colorScheme.error)
        }
        item { OutlinedTextField(value = password, onValueChange = { password = it.take(128) },
            label = { Text("教务密码") }, singleLine = true, enabled = !busy,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()) }
        item {
            Button(enabled = !busy && password.isNotEmpty() && request?.valid() != false, onClick = {
                if (busy) return@Button
                clearRoom()
                focus.clearFocus()
                val entered = password
                password = ""
                busy = true
                message = "正在提交本人查询…"
                scope.launch {
                    try {
                        val fresh = repo.query(entered, request) { message = it }
                        ensureActive()
                        val merged = mergeJw(report, fresh, request)
                        report = merged
                        val target = if (request?.ids?.size == 1) fresh?.sections?.singleOrNull()?.id else null
                        select(merged?.sections?.indexOfFirst { it.id == target } ?: -1)
                    } finally { busy = false }
                }
            }) { Text(listOf("查询全部个人栏目", "查询选中栏目", "查询空教室")[mode]) }
            Row { TextButton(onClick = onTimetable) { Text("打开课表") }
                TextButton(onClick = { official = true }) { Text("校方认证与办理") } }
            if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
        }
        val snapshot = report
        if (snapshot != null && part == null) {
            item { Text("学业概览", style = MaterialTheme.typography.titleLarge) }
            if (snapshot.agenda.isNotEmpty()) {
                item { Text("近期安排", style = MaterialTheme.typography.titleMedium) }
                items(snapshot.agenda) { event ->
                    val target = snapshot.sections.indexOfFirst { it.id == event.sectionId }
                    if (target >= 0) OutlinedCard(onClick = { select(target) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(event.`when`, style = MaterialTheme.typography.labelMedium)
                            Text(event.title, style = MaterialTheme.typography.titleMedium)
                            Text(event.detail, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            items(snapshot.sections.indices.chunked(2)) { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { i ->
                        val section = snapshot.sections[i]
                        FilledTonalButton(onClick = { select(i) }, modifier = Modifier.weight(1f),
                            shape = MaterialTheme.shapes.medium) {
                            Column { Text(section.title); Text(section.statusText(), style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        if (part != null) {
            item {
                TextButton(onClick = { select(-1) }) { Text("返回学业概览") }
            }
            item {
                Text(part.title, style = MaterialTheme.typography.titleLarge)
                Text(part.statusText(), color = if (part.stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                if ((part.views.isEmpty() || part.id == "rooms") && part.summary.isNotBlank()) Text(part.summary)
                if (part.state != "official" && part.note.isNotBlank()) Text(part.note)
            }
            if (part.views.any { it.term.isNotEmpty() }) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    part.views.forEach { view ->
                        FilterChip(selected = term == view.term, onClick = { term = view.term; day = 0; week = 0 },
                            label = { Text(view.term.ifEmpty { "全部学期" }) })
                    }
                }
            }
            val metrics = part.views.firstOrNull { it.term == term }?.metrics.orEmpty()
            items(metrics.chunked(2)) { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pair.forEach { metric ->
                        Card(Modifier.weight(1f)) {
                            Column(Modifier.padding(8.dp)) {
                                Text(metric.label, style = MaterialTheme.typography.labelMedium)
                                Text(metric.value, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            }
            part.chartsFor(term).forEach { chart ->
                item { Text(chart.title, style = MaterialTheme.typography.titleMedium) }
                items(chart.points) { point ->
                    val value = point.value.toString().removeSuffix(".0")
                    Text("${point.label}　$value${chart.unit}", style = MaterialTheme.typography.labelMedium)
                    LinearProgressIndicator(progress = { (point.value / chart.max.coerceAtLeast(1.0)).coerceIn(0.0, 1.0).toFloat() },
                        modifier = Modifier.fillMaxWidth())
                }
            }
            if (part.id == "timetable" && part.items.any { it.weekday > 0 }) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    days.forEachIndexed { i, label ->
                        FilterChip(selected = day == i, onClick = { day = i }, label = { Text(label) })
                    }
                }
            }
            val scoped = part.items.filter { term.isEmpty() || it.term == term }
            val weeks = scoped.flatMap { it.weeks }.distinct().sorted()
            if (weeks.isNotEmpty()) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf(0) + weeks).forEach { w ->
                        FilterChip(selected = week == w, onClick = { week = w }, label = { Text(if (w == 0) "全部教学周" else "第 $w 周") })
                    }
                }
            }
            if (scoped.isNotEmpty()) item { OutlinedTextField(value = filter, onValueChange = { filter = it }, singleLine = true,
                label = { Text("筛选名称、地点或字段") }, modifier = Modifier.fillMaxWidth()) }
            val dayRows = scoped.filter { (day == 0 || it.weekday == day) && (week == 0 || week in it.weeks) }
            val q = filter.trim()
            val rows = dayRows.filter { it.title.contains(q, true) || it.detail.contains(q, true) ||
                it.fields.any { field -> field.value.contains(q, true) } }
            if (part.chartsFor(term).isNotEmpty() && (q.isNotBlank() || day != 0 || week != 0)) item {
                Text("图表统计所选学期，筛选仅影响明细。", style = MaterialTheme.typography.bodySmall)
            }
            if (part.state in listOf("ready", "empty", "partial")) {
                item { Text((if (term.isEmpty()) "已读取 " else "本学期 ") + scoped.size + " 条" +
                    (part.total?.takeIf { term.isEmpty() && it != part.items.size }?.let { " / 学校共 " + it + " 条" } ?: "") +
                    (if (day > 0) " · " + days[day] + " " + dayRows.size + " 条" else "") +
                    (if (week > 0) " · 第 $week 周 " + dayRows.size + " 条" else "") +
                    (if (filter.isBlank()) "" else " · 匹配 " + rows.size + " 条")) }
            }
            items(rows) { row ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(row.title, style = MaterialTheme.typography.titleMedium)
                        if (row.highlight.isNotEmpty()) Text(row.highlight, color = MaterialTheme.colorScheme.primary)
                        row.fields.forEach { field ->
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                Text(field.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Text(field.value, modifier = Modifier.weight(2f), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (row.fields.isEmpty() && row.detail.isNotBlank()) Text(row.detail, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
