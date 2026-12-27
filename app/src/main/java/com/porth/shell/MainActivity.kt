package com.porth.shell

import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewFeature

class MainActivity : AppCompatActivity() {
    private val permissions = PermissionCoordinator(this)
    private val documents = DocumentSaver(this)
    private var shell: WebShell? = null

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

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val app = WebShell(this, permissions, documents)
        shell = app
        setContentView(app.root)
        app.start(intent.link())
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (app.goBack()) return
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (shell?.openLink(intent.link()) == true) setIntent(intent)
    }

    private fun Intent.link() = dataString.takeIf { action == Intent.ACTION_VIEW }

    override fun onDestroy() {
        shell?.close()
        shell = null
        super.onDestroy()
    }
}
