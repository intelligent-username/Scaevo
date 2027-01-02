package com.scaevo.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.scaevo.data.settings.weekStart
import com.scaevo.ui.blocklist.BlocklistScreen
import com.scaevo.ui.components.MorphingTitle
import com.scaevo.ui.components.SegmentBar
import com.scaevo.ui.dashboard.DashboardScreen
import com.scaevo.ui.focus.FocusScreen
import com.scaevo.ui.permissions.PermissionsScreen
import com.scaevo.ui.permissions.PermissionsViewModel
import com.scaevo.ui.report.Period
import com.scaevo.ui.report.ReportRange
import com.scaevo.ui.report.ReportScreen
import com.scaevo.ui.settings.SettingsScreen
import com.scaevo.ui.theme.LocalAppearance
import com.scaevo.ui.utils.isAccessibilityServiceEnabled
import java.time.LocalDate
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppNavGraph(shortcut: String?, consumed: () -> Unit) {
    val helper = hiltViewModel<PermissionsViewModel>().helper
    val context = LocalContext.current
    fun ready() = helper.hasUsagePermission() && isAccessibilityServiceEnabled(context)
    var granted by remember { mutableStateOf(ready()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        granted = ready()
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
    val root = route == "main"
    val pagerState = rememberPagerState(pageCount = { routes.size })
    val pagerScope = rememberCoroutineScope()
    val pageStates = rememberSaveableStateHolder()
    val selected = if (root) pagerState.currentPage else when (route) {
        "report" -> 1
        else -> routes.indexOf(route).coerceAtLeast(0)
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val rtlSign = if (rtl) -1 else 1
    val pageMs = if (appearance.reducedMotion) 0 else 300
    val pageEasing = CubicBezierEasing(0.32f, 0f, 0.22f, 1f)
    fun index(route: String?): Int = when (route?.substringBefore('/')) {
        "main" -> pagerState.currentPage
        "dashboard" -> 0
        "reports", "report" -> 1
        "budgets" -> 2
        "focus" -> 3
        else -> 4
    }
    fun pageDirection(fromRoute: String?, toRoute: String?): Int =
        (if (index(toRoute) >= index(fromRoute)) 1 else -1) * rtlSign
    fun showTab(index: Int) {
        if (index !in routes.indices) return
        if (route != "main") nav.popBackStack("main", false)
        pagerScope.launch {
            if (appearance.reducedMotion) pagerState.scrollToPage(index)
            else {
                val steps = kotlin.math.abs(index - pagerState.currentPage)
                val duration = pageMs + 45 * (steps - 1).coerceAtLeast(0)
                pagerState.animateScrollToPage(index, animationSpec = tween(duration, easing = pageEasing))
            }
        }
    }
    fun openNested(dest: String) {
        if (route == "main") nav.navigate(dest) { launchSingleTop = true }
        else nav.navigate(dest) { popUpTo("main"); launchSingleTop = true }
    }
    fun report(range: ReportRange, pkg: String? = null) {
        nav.navigate("report/${range.period}/${range.start.toEpochDay()}/${range.end.toEpochDay()}/${android.net.Uri.encode(pkg ?: "-")}")
    }
    var refreshRevision by remember { mutableIntStateOf(0) }
    BackHandler(enabled = root && pagerState.currentPage != 0) {
        showTab(0)
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        if (root) Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MorphingTitle(listOf("Home", "Reports", "Budgets", "Focus")[selected], Modifier.weight(1f))
            if (selected == 0) {
                IconButton(onClick = { refreshRevision++ }) { Icon(Icons.Outlined.Refresh, "Refresh usage") }
                IconButton(onClick = { openNested("settings") }) { Icon(Icons.Outlined.Settings, "Settings") }
            }
        }
        NavHost(
            navController = nav,
            startDestination = "main",
            modifier = Modifier.weight(1f),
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
            }
        ) {
            composable("main") {
                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                    pageStates.SaveableStateProvider(routes[page]) {
                        Box(
                            Modifier.fillMaxSize().graphicsLayer {
                                val transformation = if (appearance.reducedMotion) 0f else kotlin.math.abs(
                                    (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                                ).coerceIn(0f, 1f)
                                val scale = 1f - transformation * .08f
                                scaleX = scale
                                scaleY = scale
                                alpha = 1f - transformation * .35f
                            }
                        ) {
                            when (page) {
                                0 -> DashboardScreen(hiltViewModel(), ::report, refreshRevision)
                                1 -> ReportScreen(
                                    hiltViewModel(),
                                    ReportRange.calendar(Period.Week, LocalDate.now(), LocalAppearance.current.weekStart),
                                    null,
                                    { showTab(0) },
                                    ::report,
                                    showRootTitle = false
                                )
                                2 -> BlocklistScreen(hiltViewModel(), showRootTitle = false, active = root && pagerState.currentPage == 2)
                                else -> FocusScreen(
                                    hiltViewModel(),
                                    hiltViewModel(),
                                    { showTab(0) },
                                    showTitle = false,
                                    active = root && pagerState.currentPage == 3
                                )
                            }
                        }
                    }
                }
            }
            composable("report/{period}/{start}/{end}/{pkg}") { entry ->
                val args = checkNotNull(entry.arguments)
                fun arg(key: String) = checkNotNull(args.getString(key))
                val range = ReportRange(Period.valueOf(arg("period")), LocalDate.ofEpochDay(arg("start").toLong()),
                    LocalDate.ofEpochDay(arg("end").toLong()))
                ReportScreen(hiltViewModel(), range, arg("pkg").takeUnless { it == "-" }, { nav.popBackStack() }, ::report, nested = true)
            }
            composable("settings") { SettingsScreen(hiltViewModel()) { nav.popBackStack() } }
        }
        SegmentBar(
            listOf("Home", "Reports", "Budgets", "Focus"),
            selected,
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            57.dp
        ) { showTab(it) }
    }
    LaunchedEffect(shortcut) {
        if (shortcut != null) {
            when {
                shortcut in routes -> showTab(routes.indexOf(shortcut))
                shortcut == "presets" -> showTab(3)
                shortcut == "settings" -> openNested(shortcut)
                shortcut.startsWith("widget-app:") -> {
                    val pkg = shortcut.removePrefix("widget-app:")
                    if (pkg.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*"))) {
                        report(ReportRange.calendar(Period.Day, LocalDate.now()), pkg)
                    }
                }
            }
            consumed()
        }
    }
}
