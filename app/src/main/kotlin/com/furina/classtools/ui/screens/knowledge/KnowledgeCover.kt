package com.furina.classtools.ui.screens.knowledge

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.RectF
import android.util.Xml
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.caverock.androidsvg.SVG
import com.furina.classtools.data.knowledge.KnowledgeItem
import com.furina.classtools.data.knowledge.KnowledgeLinks
import com.furina.classtools.data.knowledge.KnowledgeRepository
import com.furina.classtools.data.network.NetworkClients
import com.furina.classtools.ui.screens.notices.NoticeAttachmentParser
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser

internal object KnowledgeCoverImages {
    const val MAX_BYTES = 256 * 1024
    private val slots = Semaphore(2)
    private val http = NetworkClients.attachmentClient().newBuilder()
        .cache(null).followRedirects(false).followSslRedirects(false).build()
    private val safeTags = setOf("svg","g","defs","title","desc","path","rect","circle","ellipse","line","polyline",
        "polygon","text","tspan","linearGradient","radialGradient","stop","marker","clipPath")
    private val localPaint = Regex("""url\(#[A-Za-z0-9_-]+\)""")

    private fun validDiagram(source: String): Boolean {
        if ("<!" in source || "<?" in source) return false
        val parser = Xml.newPullParser().apply { setInput(source.reader()) }
        var nodes = 0
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            if (++nodes > 1500 || parser.depth > 24 || parser.name !in safeTags ||
                (nodes == 1 && parser.name != "svg")) return false
            for (i in 0 until parser.attributeCount) {
                val name = parser.getAttributeName(i)
                val value = parser.getAttributeValue(i)
                if (name.startsWith("on", true) || name in setOf("href","style","class") ||
                    value.length > 32768 || ("url(" in value.lowercase() && !localPaint.matches(value))) return false
            }
        }
        return nodes > 0
    }

    internal fun decode(mime: String, bytes: ByteArray, article: Boolean = false): Bitmap? {
        if (bytes.isEmpty() || bytes.size > (if (article) 4 * 1024 * 1024 else MAX_BYTES)) return null
        val width = if (article) 800 else 320
        if (mime == "image/svg+xml") {
            val source = bytes.toString(Charsets.UTF_8)
            if (!validDiagram(source)) return null
            SVG.setInternalEntitiesEnabled(false)
            val picture = SVG.getFromString(source)
            val height = if (article) (width / (picture.documentAspectRatio.takeIf { it.isFinite() && it > 0 } ?: 1.6f).coerceIn(0.5f, 8f)).toInt() else 128
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                picture.renderToCanvas(Canvas(it), RectF(0f, 0f, width.toFloat(), height.toFloat()))
            }
        }
        if (mime !in setOf("image/png","image/webp","image/jpeg")) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong()*bounds.outHeight > 4_000_000) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = NoticeAttachmentParser.sampleSizeFor(bounds.outWidth, bounds.outHeight, width)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    suspend fun load(item: KnowledgeItem, token: String, client: OkHttpClient = http): Bitmap? {
        val url = KnowledgeLinks.coverUrl(item.id, item.cover) ?: return null
        return slots.withPermit {
            val pair = suspendCancellableCoroutine<Pair<String, ByteArray>?> { continuation ->
                val call = client.newCall(Request.Builder().url(url).header("X-Class-Token", token)
                    .header("Cache-Control", "no-store").header("Accept", "image/*").build())
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) { continuation.resumeWith(Result.success(null)) }
                    override fun onResponse(call: Call, response: Response) {
                        val result = runCatching { response.use {
                            val body = it.body
                            if (!it.isSuccessful || body.contentLength() > MAX_BYTES) return@use null
                            val source = body.source()
                            if (source.request(MAX_BYTES + 1L)) return@use null
                            it.header("Content-Type").orEmpty().substringBefore(';') to source.readByteArray()
                        } }
                        continuation.resumeWith(result)
                    }
                })
            }
            pair?.let { (mime, bytes) -> withContext(Dispatchers.Default) { decode(mime, bytes) } }
        }
    }
}

@Composable
internal fun KnowledgeCover(
    item: KnowledgeItem,
    token: String,
    repository: KnowledgeRepository,
    reload: () -> Unit,
    modifier: Modifier = Modifier.padding(start = 8.dp).size(88.dp, 48.dp),
) {
    val onInvalidated by rememberUpdatedState(reload)
    val image by produceState<Bitmap?>(null, item, token) {
        value = try { KnowledgeCoverImages.load(item, token) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        while (value != null) {
            delay(30_000)
            val current = try { repository.publishedVersion(item.id, token) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            if (current != item.version) {
                value = null
                onInvalidated()
            }
        }
    }
    image?.let { Image(it.asImageBitmap(), null, modifier) }
}
