package com.porth.shell

import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

internal class PermissionCoordinator(private val activity: AppCompatActivity) {
    private var pendingPermission: ((Boolean) -> Unit)? = null
    private val permissionLauncher = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val respond = pendingPermission
        pendingPermission = null
        respond?.invoke(granted)
    }

    fun request(name: String, respond: (Boolean) -> Unit) {
        if (pendingPermission != null || name !in activity.resources.getStringArray(R.array.porth_permissions)) {
            respond(false)
            return
        }
        pendingPermission = respond
        runCatching { permissionLauncher.launch("android.permission.$name") }
            .onFailure {
                pendingPermission = null
                respond(false)
            }
    }
}
