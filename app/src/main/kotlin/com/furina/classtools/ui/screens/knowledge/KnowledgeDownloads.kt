package com.furina.classtools.ui.screens.knowledge

import android.content.ContentResolver
import android.net.Uri
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebView
import android.util.Base64
import com.furina.classtools.data.knowledge.KnowledgeLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

/** Receives one user-requested export on a single-use port. No object is exposed to article frames. */
internal class KnowledgeDownloads(private val notify: (String) -> Unit) {
    private var receiving: WebMessagePort? = null
    private var pending: ByteArray? = null
    private val limit = 8 * 1024 * 1024

    fun cancel() {
        receiving?.close()
        receiving = null
        pending = null
    }

    fun receive(web: WebView, url: String, selectFile: () -> Unit) {
        if (!KnowledgeLinks.isStudioPage(web.url.orEmpty()) || !url.startsWith("blob:" + KnowledgeLinks.ORIGIN + "/")) {
            notify("此资源请在知识工坊网页中导出")
            return
        }
        cancel()
        val ticket = UUID.randomUUID().toString()
        val script = """
            (() => {
              if (location.origin !== ${JSONObject.quote(KnowledgeLinks.ORIGIN)} || location.pathname !== '/knowledge/') return;
              const receive = async e => {
                if (!e.isTrusted || e.source !== null || e.data !== ${JSONObject.quote(ticket)} || e.ports.length !== 1) return;
                window.removeEventListener('message', receive);
                const port = e.ports[0];
                try {
                  const blob = await (await fetch(${JSONObject.quote(url)}, {credentials:'omit'})).blob();
                  if (blob.size > $limit) throw Error();
                  const reader = new FileReader();
                  reader.onload = () => { port.postMessage(String(reader.result).split(',')[1]); port.close(); };
                  reader.onerror = () => { port.postMessage('!'); port.close(); };
                  reader.readAsDataURL(blob);
                } catch { port.postMessage('!'); port.close(); }
              };
              window.addEventListener('message', receive);
              setTimeout(() => window.removeEventListener('message', receive), 12000);
            })()
        """.trimIndent()
        web.evaluateJavascript(script) {
            if (!KnowledgeLinks.isStudioPage(web.url.orEmpty())) return@evaluateJavascript
            val channel = web.createWebMessageChannel()
            val port = channel[0]
            receiving = port
            port.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                override fun onMessage(source: WebMessagePort, message: WebMessage) {
                    if (receiving !== source) return
                    port.close(); receiving = null
                    val base64 = message.data
                    if (base64 == null || base64 == "!" || base64.length > (limit+2)/3*4) {
                        notify("导出失败，单个移动端导出文件上限为 8 MiB")
                        return
                    }
                    pending = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
                    if (pending != null) selectFile() else notify("导出内容无效")
                }
            })
            web.postWebMessage(WebMessage(ticket, arrayOf(channel[1])), Uri.parse(KnowledgeLinks.ORIGIN))
            web.postDelayed({ if (receiving === port) { cancel(); notify("导出超时，请重试") } }, 15000)
        }
    }

    suspend fun save(resolver: ContentResolver, destination: Uri?) {
        val bytes = pending
        pending = null
        if (destination == null || bytes == null) return
        val saved = withContext(Dispatchers.IO) {
            runCatching { resolver.openOutputStream(destination)?.use { it.write(bytes); true } == true }.getOrDefault(false)
        }
        notify(if (saved) "文件已保存" else "保存失败，请重试")
    }
}
