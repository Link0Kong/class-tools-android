package com.furina.classtools.data.knowledge

import com.furina.classtools.data.network.NetworkClients
import java.io.IOException
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal data class KnowledgePayload(val status: Int, val bytes: ByteArray, val mime: String)

internal class KnowledgeReaderApi(
    private val token: String,
    private val calls: Call.Factory = http,
) {
    companion object {
        private val base = (KnowledgeLinks.ORIGIN + "/knowledge-api/").toHttpUrl()
        private val http =
            NetworkClients.attachmentClient()
                .newBuilder()
                .cache(null)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        private val json = "application/json; charset=utf-8".toMediaType()

        internal fun address(path: String): HttpUrl {
            require(
                path.isNotEmpty() &&
                    !path.startsWith('/') &&
                    !path.contains('\\') &&
                    !path.contains('#')
            )
            val url = requireNotNull(base.resolve(path))
            require(
                url.host == base.host &&
                    url.scheme == base.scheme &&
                    url.port == base.port &&
                    url.username.isEmpty() &&
                    url.password.isEmpty() &&
                    url.encodedPath.startsWith(base.encodedPath)
            )
            return url
        }
    }

    suspend fun read(
        path: String,
        method: String = "GET",
        body: String = "",
        anonymous: Boolean = false,
        runtime: Boolean = false,
    ): KnowledgePayload {
        val url =
            if (runtime) (KnowledgeLinks.ORIGIN + "/knowledge/core/vendor/offline.js").toHttpUrl()
            else address(path)
        val req = Request.Builder().url(url).header("Cache-Control", "no-store")
        if (!runtime && !anonymous && token.isNotBlank()) req.header("X-Class-Token", token)
        require(method in setOf("GET", "PUT", "POST", "DELETE"))
        req.method(method, if (method == "GET") null else body.toRequestBody(json))
        return suspendCancellableCoroutine { continuation ->
            val call = calls.newCall(req.build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val result = runCatching {
                            response.use {
                                val limit =
                                    if (path.contains("/exports/")) 64L * 1024 * 1024
                                    else if (path.contains("/assets/")) 4L * 1024 * 1024
                                    else 12L * 1024 * 1024
                                val source = it.body.source()
                                require(
                                    it.body.contentLength() <= limit && !source.request(limit + 1)
                                ) {
                                    "内容超过大小限制"
                                }
                                KnowledgePayload(
                                    it.code,
                                    source.readByteArray(),
                                    it.header("Content-Type").orEmpty().substringBefore(';'),
                                )
                            }
                        }
                        if (continuation.isActive) continuation.resumeWith(result)
                    }
                }
            )
        }
    }
}
