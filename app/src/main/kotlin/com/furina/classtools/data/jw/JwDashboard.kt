package com.furina.classtools.data.jw

import com.furina.classtools.data.network.ApiClient
import com.furina.classtools.data.network.ApiResult
import com.furina.classtools.data.network.NetJson
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Serializable data class JwRecord(val title: String, val detail: String = "", val term: String = "", val highlight: String = "", val weekday: Int = 0,
    val fields: List<JwMetric> = emptyList(), val weeks: List<Int> = emptyList())
@Serializable data class JwBand(val label: String, val count: Int)
@Serializable data class JwMetric(val label: String, val value: String)
@Serializable data class JwPoint(val label: String, val value: Double)
@Serializable data class JwChart(val title: String, val unit: String, val max: Double, val points: List<JwPoint>)
@Serializable data class JwView(val term: String, val metrics: List<JwMetric>, val charts: List<JwChart>)
@Serializable data class JwEvent(val sectionId: String, val title: String, val `when`: String, val detail: String)
@Serializable data class JwSection(
    val id: String, val title: String, val state: String, val note: String = "",
    val items: List<JwRecord>, val bars: List<JwBand> = emptyList(),
    val summary: String = "", val total: Int? = null, val views: List<JwView> = emptyList(),
    val readAt: String = "", val events: List<JwEvent>? = null, val reason: String = "", val stale: Boolean = false,
)
@Serializable data class JwReport(val version: Int, val fetchedAt: String, val sections: List<JwSection>, val agenda: List<JwEvent> = emptyList())

val jwSchoolZone: ZoneId = ZoneId.of("Asia/Shanghai")
private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).withZone(jwSchoolZone)
private fun schoolTime(stamp: String) = runCatching { timeFormat.format(Instant.parse(stamp)) }.getOrDefault("")
private val fixed = linkedMapOf("grades" to "课程成绩", "exams" to "考试安排", "timetable" to "个人课表",
    "enroll" to "选课轮次", "notices" to "教务公告", "plan" to "培养方案", "delayed" to "缓考记录", "social" to "社会考试")

fun jwChoices(report: JwReport?) = fixed.toList() + report?.sections.orEmpty()
    .filter { it.id !in fixed && it.id != "rooms" && it.id != "other" }.map { it.id to it.title } + ("other" to "学校开放的其他栏目")

data class JwScope(val ids: List<String>, val date: String = "", val first: Int = 1, val last: Int = 2) {
    fun valid() = if ("rooms" !in ids) ids.isNotEmpty() else ids.size == 1 && first in 1..24 && last in first..24 &&
        runCatching { LocalDate.parse(date).year in 2000..2100 }.getOrDefault(false)
    fun includes(id: String) = id in ids || ("other" in ids && id !in fixed && id != "rooms")
}

fun mergeJw(old: JwReport?, fresh: JwReport?, scope: JwScope?): JwReport? {
    val parts = linkedMapOf<String, JwSection>()
    for (item in old?.sections.orEmpty()) {
        val target = scope == null || scope.includes(item.id)
        if (item.id == "rooms" || (target && item.id == "other")) continue
        parts[item.id] = if (target && item.readAt.isNotBlank()) item.copy(stale = true) else item
    }
    val stamp = fresh?.fetchedAt ?: Instant.now().toString()
    for (item in fresh?.sections.orEmpty()) {
        if (scope?.includes(item.id) == false || (item.id == "rooms" && scope == null)) continue
        val valid = item.state == "empty" || ((item.state == "ready" || item.state == "partial") && item.items.isNotEmpty())
        if (!valid && !parts[item.id]?.readAt.isNullOrEmpty() && item.reason != "not_offered") continue
        val events = item.events ?: fresh?.agenda.orEmpty().filter { it.sectionId == item.id }
        parts[item.id] = item.copy(readAt = if (valid) item.readAt.ifEmpty { stamp } else "",
            events = if (valid && item.state != "empty") events else emptyList(), stale = false)
    }
    if (parts.isEmpty()) return null
    val time = schoolTime(stamp)
    val agenda = parts.values.flatMap { part -> part.events.orEmpty().filter {
        it.sectionId == part.id && it.`when` >= time.take(it.`when`.length)
    }.map { if (part.stale) it.copy(detail = "未更新 · " + it.detail) else it } }
        .sortedWith(compareBy({ it.`when` }, { it.title })).take(8)
    return JwReport(1, stamp, parts.values.toList(), agenda)
}

fun JwSection.statusText(): String {
    val status = when (state) {
        "ready" -> "已读完"
        "empty" -> "暂无记录"
        "partial" -> "部分已读"
        "official" -> "暂时无法识别"
        "expired" -> "登录已失效"
        else -> "暂不可用"
    }
    return listOfNotNull(if (stale) "刷新失败，保留上次结果" else status,
        items.size.takeIf { it > 0 }?.let { "$it 条" }, schoolTime(readAt).drop(5).ifBlank { null }).joinToString(" · ")
}

fun JwSection.chartsFor(term: String): List<JwChart> {
    views.firstOrNull { it.term == term }?.let { return it.charts }
    if (bars.isEmpty() || term.isNotEmpty()) return emptyList()
    return listOf(JwChart(if (id == "grades") "数值成绩分布" else "已读记录分布", "条",
        bars.maxOf { it.count }.coerceAtLeast(1).toDouble(), bars.map { JwPoint(it.label, it.count.toDouble()) }))
}
@Serializable internal data class JwReply(
    val ok: Boolean, val job_id: String = "", val status: String = "",
    val reason: String? = null, val result: JwReport? = null,
)

internal fun queryMessage(reason: String?): String = when (reason) {
    "scope" -> "请选择栏目或检查日期和节次"
    "worker" -> "按需查询服务暂不可用，请稍后重试"
    "auth" -> "请重新验证班级身份"
    "pwd", "login" -> "学校登录失败，请检查教务密码"
    "verification" -> "学校要求人工验证，请到学校系统完成验证"
    "agent_offline" -> "校园网代理离线，请稍后重试"
    "busy" -> "本账号已有查询正在处理"
    "expired" -> "查询已过期，请重新查询"
    "rate" -> "每小时最多查询三次，请稍后再试"
    else -> "无法完成教务查询，请稍后重试"
}

class JwDashboardRepository(private val api: ApiClient) {
    private suspend fun call(name: String, key: String, value: String, scope: JwScope? = null): JwReply? {
        val response = api.post("rpc/" + name, buildJsonObject {
            put(key, value)
            if (scope != null) {
                put("p_sections", JsonArray(scope.ids.map { JsonPrimitive(it) }))
                if ("rooms" in scope.ids) {
                    put("p_day", scope.date)
                    put("p_first", scope.first)
                    put("p_last", scope.last)
                }
            }
        }.toString())
        if (response !is ApiResult.Success) return null
        return runCatching { NetJson.decodeFromString<JwReply>(response.value) }.getOrNull()
    }

    suspend fun query(password: String, scope: JwScope? = null, progress: (String) -> Unit): JwReport? {
        if (scope?.valid() == false) { progress(queryMessage("scope")); return null }
        val start = call(if (scope == null) "jw_query_start" else "jw_query_start_selected", "p_pwd", password, scope)
        if (start?.ok != true || start.job_id.isEmpty()) {
            progress(queryMessage(start?.reason))
            return null
        }
        val until = System.nanoTime() + 240_000_000_000L
        while (System.nanoTime() < until) {
            val state = call("jw_query_status", "p_id", start.job_id)
            when {
                state == null -> progress("正在重新连接查询服务…")
                !state.ok || state.status == "failed" -> { progress(queryMessage(state.reason)); return null }
                state.status == "done" -> {
                    val report = state.result?.takeIf { it.version == 1 && it.sections.isNotEmpty() }
                    progress(if (report == null) "教务数据格式已变更，请更新客户端" else "查询完成")
                    return report
                }
                state.status == "pending" -> progress("等待校园网代理…")
                state.status == "claimed" -> progress("正在读取学校教务记录…")
                else -> { progress(queryMessage("expired")); return null }
            }
            delay(2000)
        }
        progress("等待超时，请稍后重试")
        return null
    }
}
