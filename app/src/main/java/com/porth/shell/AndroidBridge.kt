package com.porth.shell

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.util.concurrent.Executors

internal class AndroidBridge(
    private val storage: StorageManager,
    private val database: DatabaseManager,
    private val downloads: Downloads,
    private val requestPermission: (String, (Boolean) -> Unit) -> Unit,
) {
    // SQLite transactions are thread-bound. Keep every request, including
    // navigation cleanup, on this worker and reply on the WebView thread.
    private val worker = Executors.newSingleThreadExecutor()

    fun attach(view: WebView, policy: NavigationPolicy) {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            "Update Android System WebView to enable Porth."
        }
        WebViewCompat.addWebMessageListener(view, "PorthNative", policy.origins) {
            _, message, origin, mainFrame, reply ->
            if (!mainFrame || origin.toString().trimEnd('/') !in policy.origins) return@addWebMessageListener
            val data = message.data ?: return@addWebMessageListener
            worker.execute {
                val response = JSONObject()
                try {
                    val request = JSONObject(data)
                    response.put("id", request.getLong("id"))
                    if (request.getString("method") == "requestPermission") {
                        val name = request.getJSONArray("args").getString(0)
                        view.post {
                            requestPermission(name) { granted ->
                                reply.postMessage(response.put("result", granted.toString()).toString())
                            }
                        }
                        return@execute
                    }
                    response.put("result", dispatch(request))
                } catch (error: Exception) {
                    response.put("error", error.message ?: "Native request failed")
                }
                view.post { reply.postMessage(response.toString()) }
            }
        }
    }

    private fun dispatch(request: JSONObject): String {
        val args = request.getJSONArray("args")
        fun arg(index: Int) = args.getString(index)
        fun params() = if (args.isNull(1)) null else arg(1)
        return when (request.getString("method")) {
            "storageGet" -> storage.get(arg(0)) ?: "__porth_null__"
            "storageSet" -> storage.set(arg(0), arg(1))
            "storageDelete" -> storage.delete(arg(0))
            "storageClear" -> storage.clear()
            "storageKeys" -> storage.keys()
            "dbQuery" -> database.query(arg(0), params(), arg(2))
            "dbQueryRaw" -> database.queryRaw(arg(0), params(), arg(2))
            "saveBlob" -> downloads.saveBlob(arg(0), arg(1))
            else -> error("Unknown native method")
        }
    }

    fun reset() = worker.execute { database.resetTransaction() }

    fun close() {
        worker.execute { database.close() }
        worker.shutdown()
    }
}
