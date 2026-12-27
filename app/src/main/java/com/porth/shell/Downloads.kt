package com.porth.shell

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

internal class Downloads(private val context: Context, private val choose: (String, ByteArray) -> Unit) {
    fun attach(view: WebView, policy: NavigationPolicy) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(view, BLOB_HANDLER, policy.origins)
        }
        view.setDownloadListener { url, agent, disposition, mime, _ ->
            runCatching {
                val uri = Uri.parse(url)
                require(uri.scheme == "https" || (uri.scheme == "http" && policy.isAllowedNavigation(java.net.URI(url))))
                val name = safeName(URLUtil.guessFileName(url, disposition, mime))
                val request = DownloadManager.Request(uri).apply {
                    setTitle(name)
                    setMimeType(mime)
                    addRequestHeader("User-Agent", agent)
                    CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    if (Build.VERSION.SDK_INT >= 29) setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                    else setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, name)
                }
                context.getSystemService(DownloadManager::class.java).enqueue(request)
            }.onFailure { Toast.makeText(context, "Download unavailable", Toast.LENGTH_SHORT).show() }
        }
    }

    fun saveBlob(name: String, encoded: String): String {
        require(encoded.length <= 12 * 1024 * 1024)
        choose(safeName(name), Base64.decode(encoded, Base64.DEFAULT))
        return "ok"
    }

    private fun safeName(name: String) =
        name.substringAfterLast('/').substringAfterLast('\\').trim('.').take(160).ifBlank { "download" }

    companion object {
        private val BLOB_HANDLER = """
            if (window === top) document.addEventListener('click', event => {
              const a = event.target.closest?.('a[download]')
              if (!a || a.protocol !== 'blob:' || event.defaultPrevented) return
              event.preventDefault()
              fetch(a.href).then(r => r.blob()).then(blob => {
                if (blob.size > 9 * 1024 * 1024) throw Error('Blob download exceeds 9 MiB')
                const reader = new FileReader()
                reader.onload = () => PorthNative.postMessage(JSON.stringify({
                  id: -1, method: 'saveBlob', args: [a.download, reader.result.split(',')[1]]
                }))
                reader.readAsDataURL(blob)
              }).catch(error => alert(error.message))
            }, true)
        """.trimIndent()
    }
}
