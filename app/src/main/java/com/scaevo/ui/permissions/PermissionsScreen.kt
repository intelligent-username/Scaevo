package com.scaevo.ui.permissions

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.scaevo.R
import com.scaevo.data.usage.UsageStatsHelper
import com.scaevo.blocking.AppBlockingAccessibilityService
import com.scaevo.ui.utils.isAccessibilityServiceEnabled

@Composable
fun PermissionsScreen(onAllGranted: () -> Unit, usageStatsHelper: UsageStatsHelper) {
    val context = LocalContext.current
    var usage by remember { mutableStateOf(false) }
    var service by remember { mutableStateOf(false) }
    var battery by remember { mutableStateOf(false) }
    var alerts by remember { mutableStateOf(false) }
    var requested by remember { mutableStateOf(false) }
    var openedUsage by rememberSaveable { mutableStateOf(false) }
    var offerRecovery by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { alerts = it }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        usage = usageStatsHelper.hasUsagePermission()
        if (usage || openedUsage) offerRecovery = !usage && Build.VERSION.SDK_INT >= 33
        openedUsage = false
        service = isAccessibilityServiceEnabled(context)
        battery = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
        alerts = context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
    }
    val app = Uri.fromParts("package", context.packageName, null)
    fun open(intent: Intent, fallback: Intent? = null) {
        error = runCatching { context.startActivity(intent) }.isFailure &&
            (fallback == null || runCatching { context.startActivity(fallback) }.isFailure)
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Set up Scaevo", style = MaterialTheme.typography.displaySmall)
        Text("Enable usage and accessibility access to continue. Scaevo processes activity on this phone.")
        if (offerRecovery && !usage) {
            Text("Usage access still off?", style = MaterialTheme.typography.titleMedium)
            Text("If Android restricted this setting, open Scaevo’s App info. Tap More (⋮) → Allow restricted settings, confirm, then return here and retry usage access.")
            FilledTonalButton(onClick = { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)) }) {
                Text("Restricted settings · App info")
            }
        }
        Access("Usage access", "Choose Scaevo and allow usage access to measure time in each app.", usage) {
            openedUsage = true
            open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, app), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            if (error) {
                openedUsage = false
                offerRecovery = Build.VERSION.SDK_INT >= 33
            }
        }
        Access("Accessibility", context.getString(R.string.accessibility_service_description) +
            " If Android shows a list, choose Installed apps, then Scaevo.", service) {
            val component = ComponentName(context, AppBlockingAccessibilityService::class.java).flattenToString()
            // Some Android builds support the service detail action. Others only expose the list.
            open(Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .putExtra(Intent.EXTRA_COMPONENT_NAME, component),
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .putExtra(":settings:fragment_args_key", component))
        }
        if (!service && !offerRecovery) {
            Text("Restricted setting?", style = MaterialTheme.typography.titleMedium)
            Text("In App info, tap More → Allow restricted settings if available. Confirm on your phone, then return here to enable accessibility.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)) }) {
                Text("Open Scaevo app info")
            }
        }
        Text("Optional", style = MaterialTheme.typography.titleLarge)
        Access("Budget warnings", "Receive alerts at the intervals chosen in Settings.", alerts) {
            if (Build.VERSION.SDK_INT >= 33 && !requested) {
                requested = true
                permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            } else open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
        Access("Background access", "Reduce battery restrictions that can interrupt blocking.", battery) {
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
        }
        if (Build.MANUFACTURER.equals("samsung", true)) {
            Text("On Samsung, go to Battery → Background usage limits → Never sleeping apps and add Scaevo.")
        }
        if (error) Text("Open Android Settings manually on this device.", color = MaterialTheme.colorScheme.error)
        Button(onClick = onAllGranted, enabled = usage && service, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text("Continue")
        }
    }
}

@Composable
private fun Access(title: String, help: String, granted: Boolean, open: () -> Unit) {
    Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (granted) Text("Enabled", color = MaterialTheme.colorScheme.primary)
        else {
            Text(help, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = open) { Text("Enable ${title.lowercase()}") }
        }
    }
}
