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
import com.furina.classtools.data.jw.JwDashboardRepository
import com.furina.classtools.data.jw.JwReport
import com.furina.classtools.data.jw.chartsFor
import com.furina.classtools.data.jw.statusText
import kotlinx.coroutines.launch

@Composable
fun JwDashboardScreen(sid: String, repo: JwDashboardRepository, onBack: () -> Unit, onTimetable: () -> Unit) {
    var official by remember { mutableStateOf(false) }
    if (official) {
        JwEntryScreen(sid = sid, onBack = { official = false })
        return
    }
    val scope = rememberCoroutineScope()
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
    fun select(next: Int) { index = next; term = ""; day = 0; filter = "" }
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
        item { Text("输入当前班级账号对应的教务密码，查看本人学业记录。查询结果可在十分钟内取回。") }
        item { OutlinedTextField(value = password, onValueChange = { password = it.take(128) },
            label = { Text("教务密码") }, singleLine = true, enabled = !busy,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()) }
        item {
            Button(enabled = !busy && password.isNotEmpty(), onClick = {
                val entered = password
                password = ""
                busy = true
                message = "正在提交本人查询…"
                scope.launch {
                    try {
                        val fresh = repo.query(entered) { message = it }
                        if (fresh != null) { report = fresh; select(-1) }
                    } finally { busy = false }
                }
            }) { Text("查询我的教务") }
            Row { TextButton(onClick = onTimetable) { Text("打开课表") }
                TextButton(onClick = { official = true }) { Text("到学校系统办理") } }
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
                if (part.views.isEmpty() && part.summary.isNotBlank()) Text(part.summary)
                if (part.note.isNotBlank()) Text(part.note)
            }
            if (part.views.any { it.term.isNotEmpty() }) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    part.views.forEach { view ->
                        FilterChip(selected = term == view.term, onClick = { term = view.term; day = 0 },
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
            item { OutlinedTextField(value = filter, onValueChange = { filter = it }, singleLine = true,
                label = { Text("筛选课程、学期或地点") }, modifier = Modifier.fillMaxWidth()) }
            val scoped = part.items.filter { term.isEmpty() || it.term == term }
            val dayRows = if (day == 0) scoped else scoped.filter { it.weekday == day }
            val rows = dayRows.filter { it.title.contains(filter.trim(), true) || it.detail.contains(filter.trim(), true) }
            item { Text((if (term.isEmpty()) "已读取 " else "本学期 ") + scoped.size + " 条" +
                (part.total?.takeIf { term.isEmpty() && it != part.items.size }?.let { " / 学校共 " + it + " 条" } ?: "") +
                (if (day > 0) " · " + days[day] + " " + dayRows.size + " 条" else "") +
                (if (filter.isBlank()) "" else " · 匹配 " + rows.size + " 条")) }
            items(rows) { row ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(row.title, style = MaterialTheme.typography.titleMedium)
                        if (row.highlight.isNotEmpty()) Text(row.highlight, color = MaterialTheme.colorScheme.primary)
                        if (row.detail.isNotBlank()) Text(row.detail, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
