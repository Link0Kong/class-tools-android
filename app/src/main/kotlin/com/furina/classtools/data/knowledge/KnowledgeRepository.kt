package com.furina.classtools.data.knowledge

import com.furina.classtools.data.network.ApiRequest
import com.furina.classtools.data.network.HttpMethod
import com.furina.classtools.data.network.HttpTransport
import com.furina.classtools.data.network.NetJson
import com.furina.classtools.data.network.OkHttpTransport
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object KnowledgeLinks {
    const val ORIGIN = "https://tool.furina.fun"
    private val articleId = Regex("[A-Za-z0-9_-]{1,100}")
    private val shareId = Regex("[A-Za-z0-9_-]{1,200}")
    fun coverUrl(id: String, reference: String): String? {
        if (!articleId.matches(id)) return null
        val prefix = "/knowledge-api/articles/$id/assets/"
        val key = reference.removePrefix(prefix).removePrefix("asset:")
        if (!articleId.matches(key)) return null
        return ORIGIN + prefix + key
    }
    fun reader(id: String = "", share: String = "", section: String = "", lab: String = "", block: String = ""): String =
        "$ORIGIN/knowledge/".toHttpUrl().newBuilder().apply {
            addQueryParameter("native", "1")
            if (articleId.matches(id)) addQueryParameter("article", id)
            if (shareId.matches(share)) addQueryParameter("share", share)
            if (lab.matches(Regex("[a-zA-Z0-9_-]{1,1160}"))) addQueryParameter("lab",lab)
            if (articleId.matches(block)) addQueryParameter("block",block)
            if (section in setOf("notes", "preferences")) fragment(section)
        }.build().toString()

    fun isStudioPage(raw: String): Boolean {
        val url = raw.toHttpUrlOrNull() ?: return false
        return url.scheme == "https" && url.host == "tool.furina.fun" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.encodedPath == "/knowledge/"
    }

    fun fromShare(raw: String): String? {
        if (!isStudioPage(raw) || raw.length > 1200) return null
        val url = raw.toHttpUrl()
        val id = url.queryParameter("article")?.takeIf(articleId::matches) ?: return null
        val share = url.queryParameter("share").orEmpty()
        if (share.isNotEmpty() && !shareId.matches(share)) return null
        val lab = url.queryParameter("lab")?.let {
            if (it.matches(Regex("[A-Za-z0-9_-]{1,1160}"))) it else "invalid"
        }.orEmpty()
        val link = reader(id, share, lab = lab, block = url.queryParameter("block").orEmpty())
        // MainActivity and the reader both validate this URL. Keep the public length limit
        // inclusive even when the internal native marker would push it over the boundary.
        return if (link.length <= 1200) link else link.replace("?native=1&", "?")
    }
}

data class KnowledgeItem(val id: String, val title: String, val summary: String, val author: String, val category: String,
    val cover: String = "", val version: Int = 0, val reason: String = "", val progress: Double = 0.0)
data class KnowledgePage(val items: List<KnowledgeItem>, val total: Int, val nextCursor: String? = null)

/** 知识服务返回的错误；保留状态码，让调用方识别旧版服务缺少的接口（404）并降级。 */
class KnowledgeHttpException(val status: Int, message: String) : IllegalStateException(message)

/** `/me` 中客户端实际使用的服务能力。旧版服务不返回 `feedEnabled`，按未启用处理。 */
data class KnowledgeProfile(val feedEnabled: Boolean = false)

class KnowledgeRepository(private val transport: HttpTransport = OkHttpTransport(
    OkHttpTransport.defaultClient().newBuilder().followRedirects(false).followSslRedirects(false).build()
)) {
    private suspend fun get(path: String, token: String): JsonObject {
        val response = transport.execute(ApiRequest(HttpMethod.GET, KnowledgeLinks.ORIGIN + "/knowledge-api/" + path,
            mapOf("X-Class-Token" to token, "Cache-Control" to "no-store", "Accept" to "application/json")))
        if (response.status !in 200..299) throw KnowledgeHttpException(response.status, when (response.status) {
            401 -> "班级身份已失效，请重新登录"
            403 -> "没有访问权限"
            else -> "知识服务暂不可用（HTTP ${response.status}）"
        })
        return NetJson.parseToJsonElement(response.body).jsonObject
    }

    suspend fun profile(token: String): KnowledgeProfile {
        val result = get("me", token)
        return KnowledgeProfile(feedEnabled = result["feedEnabled"]?.jsonPrimitive?.booleanOrNull == true)
    }

    suspend fun dismiss(id: String, enabled: Boolean, token: String) {
        val response = transport.execute(ApiRequest(HttpMethod.POST, KnowledgeLinks.ORIGIN + "/knowledge-api/articles/$id/dismiss",
            mapOf("X-Class-Token" to token, "Content-Type" to "application/json"), buildJsonObject { put("enabled", enabled) }.toString()))
        check(response.status in 200..299) { "更新推荐反馈失败，请重试" }
    }

    suspend fun publishedVersion(id: String, token: String): Int =
        get("articles/$id/access", token).getValue("version").jsonPrimitive.int

    suspend fun shareLink(current: String, token: String): String {
        val page = requireNotNull(KnowledgeLinks.fromShare(current)).toHttpUrl()
        val id = requireNotNull(page.queryParameter("article"))
        val capability = page.queryParameter("share")
        val detail = get("articles/$id" + (capability?.let { "?share=$it" } ?: ""), token)
        val publicShare = (detail["share"] as? JsonPrimitive)?.contentOrNull
        return (KnowledgeLinks.ORIGIN + "/knowledge/").toHttpUrl().newBuilder().apply {
            addQueryParameter("article", id)
            if (detail["scope"]?.jsonPrimitive?.contentOrNull == "public" && !publicShare.isNullOrEmpty())
                addQueryParameter("share", publicShare)
        }.build().toString()
    }

    suspend fun list(
        query: String, view: String, offset: Int, token: String, cursor: String? = null,
        category: String = "", collection: String = "", tag: String = "",
    ): KnowledgePage {
        val search = KnowledgeLinks.ORIGIN.toHttpUrl().newBuilder().addQueryParameter("q", query)
            .apply {
                if (cursor != null) addQueryParameter("cursor", cursor)
                if (category.isNotBlank()) addQueryParameter("category", category.trim())
                if (collection.isNotBlank()) addQueryParameter("collection", collection.trim())
                if (tag.isNotBlank()) addQueryParameter("tag", tag.trim())
            }
            .addQueryParameter("view", view).addQueryParameter("offset", offset.toString()).addQueryParameter("limit", "30").build()
        val result = get((if (view == "for_you") "feed?" else "articles?") + search.encodedQuery, token)
        val items = result.getValue("items").jsonArray.map {
            val row = it.jsonObject
            fun field(name: String) = (row[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
            KnowledgeItem(field("id"), field("title"), field("summary"), field("author"), field("category"),
                field("cover"), row["version"]?.jsonPrimitive?.intOrNull ?: 0, field("reason"), row["progress"]?.jsonPrimitive?.doubleOrNull ?: 0.0)
        }
        return KnowledgePage(items, result["total"]?.jsonPrimitive?.intOrNull ?: items.size, result["nextCursor"]?.jsonPrimitive?.contentOrNull)
    }
}
