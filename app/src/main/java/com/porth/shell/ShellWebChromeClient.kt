package com.porth.shell

import android.app.AlertDialog
import android.os.Message
import android.os.Handler
import android.os.Looper
import android.webkit.JsPromptResult
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.widget.EditText
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.result.ActivityResultLauncher

internal class ShellWebChromeClient(
    private val dialogContext: Context,
    private val fileChooserLauncher: ActivityResultLauncher<Intent>,
    private val navigate: (Uri) -> Unit,
    private val debugLogging: Boolean,
) : WebChromeClient() {

    var filePathCallback: ValueCallback<Array<Uri>>? = null
        private set

    fun finishFileChooser(uris: Array<Uri>?) {
        val callback = filePathCallback
        filePathCallback = null
        callback?.onReceiveValue(uris)
    }

    override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean {
        val input = EditText(dialogContext).apply {
            setText(defaultValue.orEmpty())
            selectAll()
        }
        AlertDialog.Builder(dialogContext)
            .setMessage(message)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm(input.text.toString()) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> result.cancel() }
            .setOnCancelListener { result.cancel() }
            .show()
        return true
    }

    private val main = Handler(Looper.getMainLooper())
    private val popups = mutableSetOf<Runnable>()

    fun close() {
        finishFileChooser(null)
        popups.toList().forEach { it.run() }
    }

    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
        if (!isUserGesture) return false
        val popup = WebView(dialogContext)
        val cleanup = object : Runnable {
            override fun run() {
                if (!popups.remove(this)) return
                main.removeCallbacks(this)
                popup.destroy()
            }
        }
        popups.add(cleanup)
        popup.webViewClient = object : WebViewClient() {
            private var handled = false
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!handled && request.isForMainFrame && cleanup in popups) {
                    handled = true
                    main.post(cleanup)
                    navigate(request.url)
                }
                return true
            }
        }
        main.postDelayed(cleanup, 10_000)
        (resultMsg.obj as WebView.WebViewTransport).webView = popup
        resultMsg.sendToTarget()
        return true
    }

    override fun onJsAlert(
        view: WebView?,
        url: String?,
        message: String?,
        result: JsResult?,
    ): Boolean {
        jsDialog(message, result).show()
        return true
    }

    override fun onJsConfirm(
        view: WebView?,
        url: String?,
        message: String?,
        result: JsResult?,
    ): Boolean {
        jsDialog(message, result)
            .setNegativeButton(android.R.string.cancel) { _, _ -> result?.cancel() }
            .show()
        return true
    }

    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
        if (debugLogging) {
            Log.d("PorthWeb", consoleMessage?.message() ?: "")
        }
        return true
    }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams,
    ): Boolean {
        finishFileChooser(null)
        this.filePathCallback = filePathCallback
        val intent = fileChooserParams.createIntent()
        if (intent == null) {
            finishFileChooser(null)
            return false
        }
        return try {
            fileChooserLauncher.launch(intent)
            true
        } catch (_: Exception) {
            finishFileChooser(null)
            false
        }
    }

    private fun jsDialog(message: String?, result: JsResult?): AlertDialog.Builder =
        AlertDialog.Builder(dialogContext)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm() }
            .setOnCancelListener { result?.cancel() }
}
