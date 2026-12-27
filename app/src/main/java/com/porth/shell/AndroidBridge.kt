package com.porth.shell

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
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

    private val session = DatabaseSession(database)
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0L
    private var closed = false

    fun attach(view: WebView, policy: NavigationPolicy) {
        WebViewCompat.addWebMessageListener(view, "PorthNative", policy.origins) {
            _, message, origin, mainFrame, reply ->
            if (closed || !mainFrame || origin.toString().trimEnd('/') !in policy.origins) return@addWebMessageListener
            val data = message.data ?: return@addWebMessageListener
            val document = generation
            fun respond(response: JSONObject) {
                if (!closed && document == generation) reply.postMessage(response.toString())
            }
            worker.execute {
                val response = JSONObject()
                try {
                    val request = JSONObject(data)
                    response.put("id", request.getLong("id"))
                    if (request.getString("method") == "requestPermission") {
                        val name = request.getJSONArray("args").getString(0)
                        main.post {
                            if (closed || document != generation) return@post
                            requestPermission(name) { granted ->
                                respond(response.put("result", granted.toString()))
                            }
                        }
                        return@execute
                    }
                    response.put("result", dispatch(request))
                } catch (error: Exception) {
                    response.put("error", error.message ?: "Native request failed")
                }
                main.post { respond(response) }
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
            "dbQuery", "dbQueryRaw" -> session.query(
                arg(0), params(), arg(2), request.getString("method") == "dbQueryRaw",
                if (args.isNull(3)) null else arg(3),
            )
            "dbBatch" -> database.batch(JSONArray(arg(0)))
            "dbAbort" -> {
                session.reset(arg(0))
                "ok"
            }
            "saveBlob" -> downloads.saveBlob(arg(0), arg(1))
            else -> error("Unknown native method")
        }
    }

    fun reset() {
        if (closed) return
        generation++
        worker.execute { session.reset() }
    }

    fun close() {
        if (closed) return
        closed = true
        // Drain already accepted batches before closing the SQLite connection.
        worker.execute { database.close() }
        worker.shutdown()
    }
}
