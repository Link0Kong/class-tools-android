package com.furina.classtools.data.jw

import com.furina.classtools.data.network.ApiClient
import com.furina.classtools.data.network.ApiResult
import com.furina.classtools.data.network.NetJson
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable data class JwRecord(val title: String, val detail: String = "")
@Serializable data class JwBand(val label: String, val count: Int)
@Serializable data class JwSection(
    val id: String, val title: String, val state: String, val note: String = "",
    val items: List<JwRecord>, val bars: List<JwBand> = emptyList(),
    val summary: String = "", val total: Int? = null,
)
@Serializable data class JwReport(val version: Int, val fetchedAt: String, val sections: List<JwSection>)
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
