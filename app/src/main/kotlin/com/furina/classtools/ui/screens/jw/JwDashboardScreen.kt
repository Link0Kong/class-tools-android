package com.furina.classtools.ui.screens.jw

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
    var index by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf("") }
    val part = report?.sections?.getOrNull(index)
    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("返回") }
                Text("我的教务", style = MaterialTheme.typography.headlineSmall)
            }
        }
        item { Text("用当前班级账号对应的学校密码查询。校园网代理读取你的课表、成绩、考试、选课、公告和培养记录，结果可在十分钟内取回。") }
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
                        if (fresh != null) { report = fresh; index = 0; filter = "" }
                    } finally { busy = false }
                }
            }) { Text("查询我的教务") }
            Row { TextButton(onClick = onTimetable) { Text("打开课表") }
                TextButton(onClick = { official = true }) { Text("到学校系统办理") } }
            if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
        }
        if (part != null) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    report?.sections?.forEachIndexed { i, section ->
                        FilterChip(selected = i == index, onClick = { index = i; filter = "" }, label = { Text(section.title) })
                    }
                }
            }
            item {
                Text(part.title, style = MaterialTheme.typography.titleLarge)
                if (part.summary.isNotBlank()) Text(part.summary)
                if (part.note.isNotBlank()) Text(part.note)
            }
            val peak = part.bars.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
            items(part.bars) { band ->
                Text(band.label + "　" + band.count, style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(progress = { band.count.toFloat() / peak }, modifier = Modifier.fillMaxWidth())
            }
            item { OutlinedTextField(value = filter, onValueChange = { filter = it }, singleLine = true,
                label = { Text("筛选课程、学期或地点") }, modifier = Modifier.fillMaxWidth()) }
            val rows = part.items.filter { it.title.contains(filter.trim(), true) || it.detail.contains(filter.trim(), true) }
            item { Text("已读取 " + part.items.size + " 条" +
                (part.total?.takeIf { it != part.items.size }?.let { " / 学校共 " + it + " 条" } ?: "") +
                (if (filter.isBlank()) "" else " · 匹配 " + rows.size + " 条")) }
            items(rows) { row ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(row.title, style = MaterialTheme.typography.titleMedium)
                        if (row.detail.isNotBlank()) Text(row.detail, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
