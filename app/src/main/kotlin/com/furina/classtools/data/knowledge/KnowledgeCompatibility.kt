package com.furina.classtools.data.knowledge

/**
 * 知识广场的栏目，顺序即界面顺序。
 *
 * 旧版知识服务（2026-12-03 首装）没有 `/feed`、`/preferences` 和 `/notes`。
 * `/me` 的 `feedEnabled` 是网页端与原生端共用的能力标记：缺失时视为未启用，
 * 隐藏“为你推荐”和个人记录入口，列表改用 `/articles`，避免把 404 显示给读者。
 * 服务升级后该标记恢复为 true，栏目与入口自动回来，无需再发客户端版本。
 */
internal fun knowledgeViews(feedEnabled: Boolean?): List<Pair<String, String>> {
    val views = listOf(
        "for_you" to "为你推荐",
        "latest" to "最新",
        "recommended" to "编辑精选",
        "popular" to "热门",
        "recent" to "最近更新",
        "bookmarks" to "收藏",
        "history" to "最近阅读",
    )
    return if (feedEnabled == false) views.filterNot { it.first == "for_you" } else views
}

/** 推荐接口返回 404（旧版服务没有该路由）时回退到普通列表，其余错误照常提示。 */
internal fun knowledgeFallbackView(view: String, failure: KnowledgeHttpException): String? =
    if (view == "for_you" && failure.status == 404) "latest" else null
