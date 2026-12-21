package com.scaevo.ui.nav

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.scaevo.ui.blocklist.BlocklistScreen
import com.scaevo.ui.dashboard.DashboardScreen
import com.scaevo.ui.permissions.PermissionsScreen
import com.scaevo.ui.permissions.PermissionsViewModel
import com.scaevo.ui.report.Period
import com.scaevo.ui.report.ReportRange
import com.scaevo.ui.report.ReportScreen
import com.scaevo.ui.settings.SettingsScreen
import com.scaevo.ui.utils.isAccessibilityServiceEnabled
import java.time.LocalDate

@Composable
fun AppNavGraph(shortcut: String?, consumed: () -> Unit) {
    val helper = hiltViewModel<PermissionsViewModel>().helper
    val context = LocalContext.current
    fun ready() = helper.hasUsagePermission() && isAccessibilityServiceEnabled(context)
    var granted by remember { mutableStateOf(ready()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!ready()) granted = false
    }
    if (!granted) {
        PermissionsScreen(onAllGranted = { granted = ready() }, usageStatsHelper = helper)
        return
    }
    val nav = rememberNavController()
    fun report(range: ReportRange, pkg: String? = null) {
        nav.navigate("report/${range.period}/${range.start.toEpochDay()}/${range.end.toEpochDay()}/${pkg ?: "-"}")
    }
    NavHost(navController = nav, startDestination = "dashboard") {
        composable("dashboard") {
            DashboardScreen(viewModel = hiltViewModel(),
                onNavigateToReport = { report(ReportRange.calendar(Period.Week, LocalDate.now())) },
                onNavigateToBlocklist = { nav.navigate("budgets") },
                onNavigateToAppDetail = { report(ReportRange.calendar(Period.Day, LocalDate.now()), it) },
                onNavigateToSettings = { nav.navigate("settings") })
        }
        composable("report/{period}/{start}/{end}/{pkg}") { entry ->
            val args = checkNotNull(entry.arguments)
            fun arg(key: String) = checkNotNull(args.getString(key))
            val range = ReportRange(Period.valueOf(arg("period")), LocalDate.ofEpochDay(arg("start").toLong()),
                LocalDate.ofEpochDay(arg("end").toLong()))
            ReportScreen(hiltViewModel(), range, arg("pkg").takeUnless { it == "-" }, { nav.popBackStack() }, ::report)
        }
        composable("budgets") { BlocklistScreen(hiltViewModel()) }
        composable("focus") { BlocklistScreen(hiltViewModel(), initialTab = 3) }
        composable("settings") { SettingsScreen(hiltViewModel()) { nav.popBackStack() } }
    }
    LaunchedEffect(shortcut) {
        if (shortcut == "dashboard") {
            nav.popBackStack("dashboard", false)
            consumed()
        } else if (shortcut == "focus" || shortcut == "budgets") {
            nav.navigate(shortcut) { popUpTo("dashboard"); launchSingleTop = true }
            consumed()
        }
    }
}
