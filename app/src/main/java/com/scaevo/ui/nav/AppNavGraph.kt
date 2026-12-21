package com.scaevo.ui.nav

import androidx.compose.runtime.*
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.currentBackStackEntryAsState
import com.scaevo.data.settings.weekStart
import com.scaevo.ui.components.SegmentBar
import com.scaevo.ui.focus.FocusScreen
import com.scaevo.ui.theme.LocalAppearance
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
    val appearance = LocalAppearance.current
    val routes = listOf("dashboard", "reports", "budgets", "focus", "settings")
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route.orEmpty().substringBefore('/')
    val selected = when (route) {
        "report" -> 1
        "presets" -> 2
        else -> routes.indexOf(route).coerceAtLeast(0)
    }
    fun jump(dest: String) {
        if (dest == "dashboard") nav.popBackStack("dashboard", false)
        else nav.navigate(dest) { popUpTo("dashboard"); launchSingleTop = true }
    }
    fun report(range: ReportRange, pkg: String? = null) {
        nav.navigate("report/${range.period}/${range.start.toEpochDay()}/${range.end.toEpochDay()}/${android.net.Uri.encode(pkg ?: "-")}")
    }
    val ms = if (appearance.reducedMotion) 0 else 240
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    NavHost(navController = nav, startDestination = "dashboard", modifier = Modifier.weight(1f),
        enterTransition = { slideInHorizontally(tween(ms)) { it / 5 } + fadeIn(tween(ms)) },
        exitTransition = { slideOutHorizontally(tween(ms)) { -it / 5 } + fadeOut(tween(ms)) },
        popEnterTransition = { slideInHorizontally(tween(ms)) { -it / 5 } + fadeIn(tween(ms)) },
        popExitTransition = { slideOutHorizontally(tween(ms)) { it / 5 } + fadeOut(tween(ms)) }) {
        composable("dashboard") {
            DashboardScreen(hiltViewModel(), ::report)
        }
        composable("reports") {
            ReportScreen(hiltViewModel(), ReportRange.calendar(Period.Week, LocalDate.now(), LocalAppearance.current.weekStart),
                null, { nav.popBackStack() }, ::report)
        }
        composable("report/{period}/{start}/{end}/{pkg}") { entry ->
            val args = checkNotNull(entry.arguments)
            fun arg(key: String) = checkNotNull(args.getString(key))
            val range = ReportRange(Period.valueOf(arg("period")), LocalDate.ofEpochDay(arg("start").toLong()),
                LocalDate.ofEpochDay(arg("end").toLong()))
            ReportScreen(hiltViewModel(), range, arg("pkg").takeUnless { it == "-" }, { nav.popBackStack() }, ::report)
        }
        composable("budgets") { BlocklistScreen(hiltViewModel()) }
        composable("presets") { BlocklistScreen(hiltViewModel(), initialTab = 3) }
        composable("focus") {
            FocusScreen(hiltViewModel(), hiltViewModel(), { nav.popBackStack() }, { nav.navigate("presets") })
        }
        composable("settings") { SettingsScreen(hiltViewModel()) { nav.popBackStack() } }
    }
    SegmentBar(listOf("Home", "Reports", "Budgets", "Focus", "Settings"), selected,
        Modifier.padding(horizontal = 12.dp, vertical = 6.dp), 57.dp) { i ->
        if (route != routes[i]) jump(routes[i])
    }
    }
    LaunchedEffect(shortcut) {
        if (shortcut != null) {
            if (shortcut in routes || shortcut == "presets") jump(shortcut)
            consumed()
        }
    }
}
