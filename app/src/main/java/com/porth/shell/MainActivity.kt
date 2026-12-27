package com.porth.shell

import android.annotation.SuppressLint
import android.content.Intent
import androidx.appcompat.app.AlertDialog
import androidx.webkit.WebViewFeature
import android.os.Bundle
import android.net.Uri
import android.widget.Toast
import java.net.URI
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var splashView: View
    private lateinit var webChromeClient: ShellWebChromeClient

    private var pendingPermission: ((Boolean) -> Unit)? = null
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val respond = pendingPermission
        pendingPermission = null
        respond?.invoke(granted)
    }

    private fun requestPermission(name: String, respond: (Boolean) -> Unit) {
        if (pendingPermission != null || name !in resources.getStringArray(R.array.porth_permissions)) {
            respond(false)
            return
        }
        pendingPermission = respond
        permissionLauncher.launch("android.permission.$name")
    }

    private lateinit var bridge: AndroidBridge
    private var pendingFile: ByteArray? = null
    private val saveFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pendingFile
        pendingFile = null
        if (uri != null && bytes != null) Thread {
            runCatching { checkNotNull(contentResolver.openOutputStream(uri)).use { it.write(bytes) } }
                .onFailure { runOnUiThread { Toast.makeText(this, "Save failed", Toast.LENGTH_SHORT).show() } }
        }.start()
    }

    private fun openExternal(uri: Uri) {
        if (uri.scheme !in setOf("https", "http", "tel", "mailto")) return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)) }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        webChromeClient.finishFileChooser(
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data),
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        supportActionBar?.hide()
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            AlertDialog.Builder(this)
                .setMessage("Update Android System WebView or Chrome, then retry.")
                .setPositiveButton("Retry") { _, _ -> recreate() }
                .setNegativeButton("Close") { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .show()
            return
        }
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG || BuildConfig.PORTH_WEBVIEW_DEBUG)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                allowFileAccessFromFileURLs = false
                allowUniversalAccessFromFileURLs = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                @Suppress("DEPRECATION")
                databaseEnabled = true
                setSupportMultipleWindows(true)
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
            }
        }

        splashView = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, android.R.color.white))
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.splash_background)
        }

        val storageManager = StorageManager(applicationContext)
        val databaseManager = DatabaseManager(applicationContext)
        val devUrl = resolveDevUrl()
        val policy = NavigationPolicy(devUrl)
        val downloads = Downloads(this) { name, bytes ->
            runOnUiThread {
                if (pendingFile == null && !isDestroyed) {
                    pendingFile = bytes
                    saveFile.launch(name)
                }
            }
        }
        bridge = AndroidBridge(storageManager, databaseManager, downloads, ::requestPermission)
        bridge.attach(webView, policy)
        downloads.attach(webView, policy)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/", WebViewAssetLoader.AssetsPathHandler(this))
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
            dialogContext = this,
            fileChooserLauncher = fileChooserLauncher,
            navigate = { url ->
                val trusted = runCatching { policy.isAllowedNavigation(URI(url.toString())) }.getOrDefault(false)
                if (trusted) webView.loadUrl(url.toString()) else openExternal(url)
            },
            debugLogging = BuildConfig.DEBUG || BuildConfig.PORTH_WEBVIEW_DEBUG,
        )
        webView.webChromeClient = webChromeClient

        val root = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            addView(webView)
            addView(splashView)
        }
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        webView.loadUrl(launchUrl(intent, devUrl))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_VIEW) webView.loadUrl(launchUrl(intent, resolveDevUrl()))
    }

    private fun launchUrl(intent: Intent, devUrl: String?): String {
        val base = devUrl ?: ShellUrls.INDEX_URL
        val link = intent.data ?: return base
        if (intent.action != Intent.ACTION_VIEW || !link.isHierarchical) return base
        val origins = resources.getStringArray(R.array.porth_deeplinks)
        val scheme = "${link.scheme}://"
        if (scheme !in origins && scheme + link.host !in origins) return base
        // Treat all incoming links as data. Never load an external origin.
        val route = listOfNotNull(link.host, link.encodedPath?.trimStart('/'))
            .filter { it.isNotBlank() }.joinToString("/")
        return "$base#/$route" + (link.encodedQuery?.let { "?$it" } ?: "")
    }

    override fun onDestroy() {
        if (::bridge.isInitialized) bridge.close()
        if (::webChromeClient.isInitialized) {
            webChromeClient.close()
        }
        if (::webView.isInitialized) {
            webView.destroy()
        }
        super.onDestroy()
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
            val configJson = assets.open("porth-config.json")
                .bufferedReader()
                .use { it.readText() }
            JSONObject(configJson).optString("devUrl", "").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}
