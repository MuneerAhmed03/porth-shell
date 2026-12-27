package com.porth.shell

import android.content.Intent
import android.net.Uri
import java.net.URI
import android.view.View
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject

internal class WebShell(
    private val activity: AppCompatActivity,
    permissions: PermissionCoordinator,
    documents: DocumentSaver,
) {
    private val webView = createWebView(activity)
    private val splashView = View(activity).apply {
        background = ContextCompat.getDrawable(activity, R.drawable.splash_background)
    }
    val root = FrameLayout(activity).apply {
        addView(webView)
        addView(splashView)
    }

    private val devUrl = resolveDevUrl()
    private val router = DeepLinkRouter(devUrl ?: ShellUrls.INDEX_URL, activity.resources.getStringArray(R.array.porth_deeplinks))
    private val policy = NavigationPolicy(devUrl)
    private val downloads = Downloads(activity, documents::save)
    private val bridge = AndroidBridge(
        StorageManager(activity.applicationContext),
        DatabaseManager(activity.applicationContext),
        downloads,
        permissions::request,
    )
    private val webChromeClient: ShellWebChromeClient

    private fun openExternal(uri: Uri) {
        if (uri.scheme !in setOf("https", "http", "tel", "mailto")) return
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)) }
    }

    private val fileChooserLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        finishFileChooser(
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data),
        )
    }

    private fun finishFileChooser(uris: Array<Uri>?) = webChromeClient.finishFileChooser(uris)

    init {
        bridge.attach(webView, policy)
        downloads.attach(webView, policy)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/", WebViewAssetLoader.AssetsPathHandler(activity))
            .build()

        webView.webViewClient = ShellWebViewClient(
            assetLoader = assetLoader,
            policy = policy,
            openExternal = ::openExternal,
            onPageStarted = { bridge.reset(); splashView.visibility = View.VISIBLE },
            onPageFinished = { splashView.visibility = View.GONE },
            onMainFrameError = { message -> showInlineError(message) },
        )

        webChromeClient = ShellWebChromeClient(
            dialogContext = activity,
            fileChooserLauncher = fileChooserLauncher,
            navigate = { url ->
                val trusted = runCatching { policy.isAllowedNavigation(URI(url.toString())) }.getOrDefault(false)
                if (trusted) webView.loadUrl(url.toString()) else openExternal(url)
            },
            debugLogging = BuildConfig.DEBUG || BuildConfig.PORTH_WEBVIEW_DEBUG,
        )
        webView.webChromeClient = webChromeClient

    }

    fun start(link: String?) = webView.loadUrl(router.destination(link) ?: router.home)

    fun openLink(link: String?): Boolean {
        val url = router.destination(link) ?: return false
        if (webView.url != url) webView.loadUrl(url)
        return true
    }

    fun goBack(): Boolean {
        if (!webView.canGoBack()) return false
        webView.goBack()
        return true
    }

    fun close() {
        bridge.close()
        webChromeClient.close()
        root.removeView(webView)
        webView.destroy()
    }

    private fun showInlineError(message: String) {
        splashView.visibility = View.GONE
        val escaped = message
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

        val html = """
            <!DOCTYPE html>
            <html>
            <head><meta charset="utf-8"><title>Load Error</title></head>
            <body style="font-family: sans-serif; padding: 24px;">
              <h2>Failed to load app</h2>
              <p>$escaped</p>
            </body>
            </html>
        """.trimIndent()
        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    }

    private fun resolveDevUrl(): String? {
        return try {
            val configJson = activity.assets.open("porth-config.json")
                .bufferedReader()
                .use { it.readText() }
            JSONObject(configJson).optString("devUrl", "").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}
