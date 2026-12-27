package com.porth.shell

import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

internal class DocumentSaver(private val activity: AppCompatActivity) {
    private var pendingFile: ByteArray? = null
    private val saveFile = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pendingFile
        pendingFile = null
        if (uri != null && bytes != null) Thread {
            runCatching { checkNotNull(activity.contentResolver.openOutputStream(uri)).use { it.write(bytes) } }
                .onFailure { activity.runOnUiThread { Toast.makeText(activity, "Save failed", Toast.LENGTH_SHORT).show() } }
        }.start()
    }

    fun save(name: String, bytes: ByteArray) = activity.runOnUiThread {
        if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
        if (pendingFile != null) {
            Toast.makeText(activity, "Finish the current download first", Toast.LENGTH_SHORT).show()
            return@runOnUiThread
        }
        pendingFile = bytes
        runCatching { saveFile.launch(name) }.onFailure {
            pendingFile = null
            Toast.makeText(activity, "Save unavailable", Toast.LENGTH_SHORT).show()
        }
    }
}
