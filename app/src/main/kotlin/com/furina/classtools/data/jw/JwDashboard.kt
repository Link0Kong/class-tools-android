package com.furina.classtools.data.jw

import com.furina.classtools.data.network.ApiClient
import com.furina.classtools.data.network.ApiResult
import com.furina.classtools.data.network.NetJson
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable data class JwRecord(val title: String, val detail: String = "", val term: String = "", val highlight: String = "", val weekday: Int = 0)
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
)
@Serializable data class JwReport(val version: Int, val fetchedAt: String, val sections: List<JwSection>, val agenda: List<JwEvent> = emptyList())

fun JwSection.statusText(): String {
    val status = when (state) {
        "ready" -> "已读完"
        "empty" -> "暂无记录"
        "partial" -> "部分已读"
        "official" -> "需校方查看"
        "expired" -> "登录已失效"
        else -> "暂不可用"
    }
    return if (items.isEmpty()) status else "$status · ${items.size} 条"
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
    private suspend fun call(name: String, key: String, value: String): JwReply? {
        val response = api.post("rpc/" + name, buildJsonObject { put(key, value) }.toString())
        if (response !is ApiResult.Success) return null
        return runCatching { NetJson.decodeFromString<JwReply>(response.value) }.getOrNull()
    }

    suspend fun query(password: String, progress: (String) -> Unit): JwReport? {
        val start = call("jw_query_start", "p_pwd", password)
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
