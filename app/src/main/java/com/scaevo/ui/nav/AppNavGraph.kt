package com.scaevo.ui.nav

import androidx.compose.runtime.*
import androidx.compose.animation.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.currentBackStackEntryAsState
import com.scaevo.data.settings.weekStart
import com.scaevo.ui.components.SegmentBar
import com.scaevo.ui.components.MorphingTitle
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
    val routes = listOf("dashboard", "reports", "budgets", "focus")
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route.orEmpty().substringBefore('/')
    val selected = when (route) {
        "report" -> 1
        "presets" -> 3
        else -> routes.indexOf(route).coerceAtLeast(0)
    }
    fun jump(dest: String) {
        if (dest == "dashboard") nav.popBackStack("dashboard", false)
        else nav.navigate(dest) { popUpTo("dashboard"); launchSingleTop = true }
    }
    fun report(range: ReportRange, pkg: String? = null) {
        nav.navigate("report/${range.period}/${range.start.toEpochDay()}/${range.end.toEpochDay()}/${android.net.Uri.encode(pkg ?: "-")}")
    }
    fun index(route: String?): Int = when (route?.substringBefore('/')) {
        "dashboard" -> 0
        "reports", "report" -> 1
        "budgets" -> 2
        "focus", "presets" -> 3
        else -> 4
    }
    var refreshRevision by remember { mutableIntStateOf(0) }
    val root = route in routes
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val rtlSign = if (rtl) -1 else 1
    val pageMs = if (appearance.reducedMotion) 0 else 300
    val pageEasing = CubicBezierEasing(0.2f, 0.7f, 0.2f, 1f)
    fun pageDirection(fromRoute: String?, toRoute: String?): Int =
        (if (index(toRoute) >= index(fromRoute)) 1 else -1) * rtlSign
    val swipe = if (!root) Modifier else Modifier.pointerInput(route, rtl) {
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = {
                if (kotlin.math.abs(distance) >= maxOf(48.dp.toPx(), size.width * .16f)) {
                    val step = if ((distance < 0f) != rtl) 1 else -1
                    routes.getOrNull(selected + step)?.let(::jump)
                }
            }
        ) { _, dx -> distance += dx }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().then(swipe)) {
    if (root) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        MorphingTitle(listOf("Home", "Reports", "Budgets", "Focus")[selected], Modifier.weight(1f))
        if (route == "dashboard") {
            IconButton(onClick = { refreshRevision++ }) { Icon(Icons.Outlined.Refresh, "Refresh usage") }
            IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Outlined.Settings, "Settings") }
        }
    }
    NavHost(navController = nav, startDestination = "dashboard", modifier = Modifier.weight(1f),
        enterTransition = {
            val dir = pageDirection(initialState.destination.route, targetState.destination.route)
            slideInHorizontally(tween(pageMs, easing = pageEasing)) { it * dir } +
                scaleIn(tween(pageMs, easing = pageEasing), initialScale = .94f)
        },
        exitTransition = {
            val dir = pageDirection(initialState.destination.route, targetState.destination.route)
            slideOutHorizontally(tween(pageMs, easing = pageEasing)) { -it / 3 * dir } +
                scaleOut(tween(pageMs, easing = pageEasing), targetScale = .92f)
        },
        popEnterTransition = {
            val dir = -rtlSign
            slideInHorizontally(tween(pageMs, easing = pageEasing)) { it / 3 * dir } +
                scaleIn(tween(pageMs, easing = pageEasing), initialScale = .94f)
        },
        popExitTransition = {
            val dir = -rtlSign
            slideOutHorizontally(tween(pageMs, easing = pageEasing)) { -it * dir } +
                scaleOut(tween(pageMs, easing = pageEasing), targetScale = .92f)
        }) {
        composable("dashboard") {
            DashboardScreen(hiltViewModel(), ::report, refreshRevision)
        }
        composable("reports") {
            ReportScreen(hiltViewModel(), ReportRange.calendar(Period.Week, LocalDate.now(), LocalAppearance.current.weekStart),
                null, { nav.popBackStack() }, ::report, showRootTitle = false)
        }
        composable("report/{period}/{start}/{end}/{pkg}") { entry ->
            val args = checkNotNull(entry.arguments)
            fun arg(key: String) = checkNotNull(args.getString(key))
            val range = ReportRange(Period.valueOf(arg("period")), LocalDate.ofEpochDay(arg("start").toLong()),
                LocalDate.ofEpochDay(arg("end").toLong()))
            ReportScreen(hiltViewModel(), range, arg("pkg").takeUnless { it == "-" }, { nav.popBackStack() }, ::report, nested = true)
        }
        composable("budgets") { BlocklistScreen(hiltViewModel(), showRootTitle = false) }
        composable("presets") { BlocklistScreen(hiltViewModel(), initialTab = 3) }
        composable("focus") {
            FocusScreen(hiltViewModel(), hiltViewModel(), { nav.popBackStack() }, { nav.navigate("presets") }, showTitle = false)
        }
        composable("settings") { SettingsScreen(hiltViewModel()) { nav.popBackStack() } }
    }
    SegmentBar(listOf("Home", "Reports", "Budgets", "Focus"), selected,
        Modifier.padding(horizontal = 12.dp, vertical = 6.dp), 57.dp) { i ->
        if (route != routes[i]) jump(routes[i])
    }
    }
    LaunchedEffect(shortcut) {
        if (shortcut != null) {
            if (shortcut in routes || shortcut == "presets" || shortcut == "settings") jump(shortcut)
            consumed()
        }
    }
}
