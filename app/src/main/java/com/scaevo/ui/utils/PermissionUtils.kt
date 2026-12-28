package com.scaevo.ui.utils

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.scaevo.blocking.AppBlockingAccessibilityService

/** Recheck at the action boundary: setup may have finished before the service disconnected. */
fun requireBlockingAccess(context: Context, feedback: (String) -> Unit): Boolean {
    if (isAccessibilityServiceEnabled(context)) {
        if (AppBlockingAccessibilityService.connected.value) return true
        feedback("Accessibility is enabled, but Scaevo isn’t connected yet. Try again shortly.")
        return false
    }
    feedback("Scaevo isn’t connected. Check Accessibility, then try again.")
    try {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: android.content.ActivityNotFoundException) {
        feedback("Open Settings → Accessibility and enable Scaevo, then try again.")
    } catch (_: SecurityException) {
        feedback("Android prevented opening Accessibility. Check Scaevo in Settings.")
    }
    return false
}

fun isAccessibilityServiceEnabled(context: Context): Boolean {
    // Android can temporarily unbind services during an update without revoking the grant.
    val componentName = ComponentName(context, AppBlockingAccessibilityService::class.java)
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    return enabledServices.split(":").any {
        ComponentName.unflattenFromString(it) == componentName
    }
}
