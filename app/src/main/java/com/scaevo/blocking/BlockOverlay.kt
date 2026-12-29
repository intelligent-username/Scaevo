package com.scaevo.blocking

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.scaevo.data.settings.UserSettingsRepository
import com.scaevo.data.settings.isDark
import com.scaevo.ui.theme.AppTheme
import com.scaevo.ui.theme.oceanScheme
import java.util.Date
import kotlin.math.abs

internal const val OVERLAY_WINDOW_TITLE = "Scaevo restriction"

internal enum class BlockExit { Home, Focus, Recents }

/** A null explanation means Checking, never a confirmed intervention. */
internal data class BlockOverlayModel(
    val episode: Long,
    val target: String,
    val explanation: BlockExplanation?,
    val label: String = "",
    val names: Map<String, String> = emptyMap(),
    val leaving: Boolean = false,
    val retry: Boolean = false,
    val pane: Pane? = null
) {
    val displayName get() = label.take(200).ifBlank { target }
}

internal class BlockOverlay(
    private val service: AccessibilityService,
    private val preferences: UserSettingsRepository,
    private val onFirstDraw: (BlockOverlayModel) -> Unit,
    private val onLoss: () -> Unit = {}
) {
    private val windows = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val attachment = CoverAttachment<OverlayRoot>()
    private val root get() = attachment.current

    /** True from addView until the overlay is removed or detached by the window manager. */
    val attached: Boolean
        get() = root != null

    /** Return false on window rejection so the service can report lost protection. */
    fun showOrUpdate(model: BlockOverlayModel, onExit: (BlockExit) -> Unit): Boolean {
        check(Looper.myLooper() == Looper.getMainLooper())
        root?.let {
            if (it.parent == null || it.disposed) return false
            if (it.pane != model.pane) {
                try {
                    windows.updateViewLayout(it, layout(model.pane))
                } catch (_: IllegalArgumentException) {
                    return false
                } catch (_: SecurityException) {
                    return false
                }
            }
            it.update(model, onExit)
            return true
        }
        val view = OverlayRoot(service, model, onExit) {
            if (attachment.release(it)) onLoss()
        }
        attachment.install(view)
        try {
            view.install(preferences) { if (root === view) onFirstDraw(it) }
            verifyPlacement(view)
            windows.addView(view, layout(model.pane))
            return root === view
        } catch (failure: RuntimeException) {
            if (root === view) hide()
            when (failure) {
                is WindowManager.BadTokenException, is WindowManager.InvalidDisplayException,
                is SecurityException -> return false
                else -> throw failure
            }
        }
    }

    private fun verifyPlacement(view: OverlayRoot) {
        val position = IntArray(2)
        var invalid = false
        view.viewTreeObserver.addOnPreDrawListener {
            val pane = view.pane ?: return@addOnPreDrawListener true
            view.getLocationOnScreen(position)
            if (!invalid && (position[0] != pane.left || position[1] != pane.top ||
                    view.width != pane.right - pane.left || view.height != pane.bottom - pane.top)) {
                invalid = true
                view.post { if (root === view) onLoss() }
            }
            !invalid
        }
    }

    private fun layout(pane: Pane?) = WindowManager.LayoutParams(
        MATCH_PARENT, MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        0, PixelFormat.TRANSLUCENT
    ).apply {
        title = OVERLAY_WINDOW_TITLE
        windowAnimations = 0
        if (Build.VERSION.SDK_INT >= 30) {
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (pane != null) {
            check(Build.VERSION.SDK_INT >= 30)
            gravity = Gravity.TOP or Gravity.LEFT
            x = pane.left
            y = pane.top
            width = pane.right - pane.left
            height = pane.bottom - pane.top
            flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
    }

    fun hide() {
        check(Looper.myLooper() == Looper.getMainLooper())
        val view = root ?: return
        attachment.release(view)
        try {
            if (view.parent != null) windows.removeViewImmediate(view)
        } finally {
            view.dispose()
        }
    }
}

private class OverlayRoot(
    context: Context,
    initial: BlockOverlayModel,
    private var exit: (BlockExit) -> Unit,
    private val detached: (OverlayRoot) -> Unit
) : FrameLayout(context), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry(this)
    override val viewModelStore = ViewModelStore()
    private val saved = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = saved.savedStateRegistry
    private val compose = ComposeView(context)
    private var model by mutableStateOf(initial, referentialEqualityPolicy())
    val pane get() = model.pane
    private var drawn: BlockOverlayModel? = null
    private var unregisterBack: (() -> Unit)? = null
    var disposed = false
        private set

    fun install(preferences: UserSettingsRepository, onDrawn: (BlockOverlayModel) -> Unit) {
        saved.performAttach()
        saved.performRestore(null)
        lifecycle.currentState = Lifecycle.State.CREATED
        setViewTreeLifecycleOwner(this)
        setViewTreeViewModelStoreOwner(this)
        setViewTreeSavedStateRegistryOwner(this)
        val initial = preferences.appearance.value
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val dark = initial.mode.isDark(night == Configuration.UI_MODE_NIGHT_YES)
        setBackgroundColor(oceanScheme(initial.palette, dark).background.toArgb())
        compose.setContent {
            val appearance by preferences.appearance.collectAsStateWithLifecycle()
            val current = model
            AppTheme(appearance.mode.isDark(isSystemInDarkTheme()), appearance) {
                val surface = Modifier.fillMaxSize().drawWithContent {
                    drawContent()
                    if (current === model && drawn !== current) {
                        drawn = current
                        onDrawn(current)
                    }
                }
                key(current.episode, current.target) {
                    BlockNotice(current, surface) { if (current === model && !current.leaving) exit(it) }
                }
            }
        }
        addView(compose, MATCH_PARENT, MATCH_PARENT)
    }

    fun update(next: BlockOverlayModel, onExit: (BlockExit) -> Unit) {
        exit = onExit
        if (model != next) model = next
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lifecycle.currentState = Lifecycle.State.RESUMED
        if (Build.VERSION.SDK_INT >= 33) registerBack()
    }

    @RequiresApi(33)
    private fun registerBack() {
        val dispatcher = findOnBackInvokedDispatcher() ?: return
        val consume = OnBackInvokedCallback { leaveHome() }
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, consume)
        unregisterBack = { dispatcher.unregisterOnBackInvokedCallback(consume) }
    }

    /** Back and the Home gesture dismiss the cover to the launcher underneath. */
    private fun leaveHome() {
        leave(recents = false)
    }

    private fun leave(recents: Boolean) {
        if (!model.leaving) exit(if (recents) BlockExit.Recents else BlockExit.Home)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) leaveHome()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var maxRise = 0f
    private var tracking = false
    private var swallowing = false
    // The bottom action area is ours, so its touches always reach this window even
    // when the system owns the reserved navigation gesture strip below it.
    private val actionZone by lazy { 200 * resources.displayMetrics.density }
    private val navStrip by lazy { 56 * resources.displayMetrics.density }
    private val gestureDistance by lazy { 64 * resources.displayMetrics.density }
    private val touchSlop by lazy { ViewConfiguration.get(context).scaledTouchSlop }

    private fun cancelChildren(event: MotionEvent) {
        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
        try {
            super.dispatchTouchEvent(cancel)
        } finally {
            cancel.recycle()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (tracking && event.pointerCount > 1) {
            if (swallowing) cancelChildren(event)
            tracking = false
            swallowing = false
            return super.dispatchTouchEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downTime = event.eventTime
                maxRise = 0f
                swallowing = false
                tracking = downY >= height - actionZone
            }
            MotionEvent.ACTION_MOVE -> if (tracking) {
                maxRise = maxOf(maxRise, downY - event.y)
                if (!swallowing) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (-dy > touchSlop && abs(dy) > abs(dx) * 1.2f) {
                        swallowing = true
                        cancelChildren(event)
                        return true
                    }
                } else return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (tracking) {
                tracking = false
                val wasSwallowing = swallowing
                swallowing = false
                val cancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                val held = event.eventTime - downTime >= 400L
                if (wasSwallowing) {
                    if (maxRise > gestureDistance) leave(recents = held)
                    return true
                }
                // Gesture navigation cancels the touch when it claims the bottom swipe.
                if (cancel && downY >= height - navStrip) {
                    leave(recents = held)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = true

    override fun onDetachedFromWindow() {
        detached(this)
        dispose()
        super.onDetachedFromWindow()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        unregisterBack?.invoke()
        unregisterBack = null
        compose.disposeComposition()
        lifecycle.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
        setViewTreeLifecycleOwner(null)
        setViewTreeViewModelStoreOwner(null)
        setTag(androidx.savedstate.R.id.view_tree_saved_state_registry_owner, null)
    }
}

@Composable
private fun BlockNotice(model: BlockOverlayModel, modifier: Modifier, onExit: (BlockExit) -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val checking = model.explanation == null
    Surface(modifier, color = scheme.background, contentColor = scheme.onBackground) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(10.dp).background(scheme.primary, RoundedCornerShape(50)))
                    Text(if (checking) "Checking restriction" else "App restricted",
                        Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurfaceVariant)
                }
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = scheme.surfaceVariant,
                    contentColor = scheme.onSurface,
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(model.displayName,
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (checking) {
                            Text("Working out which rule applies…", style = MaterialTheme.typography.bodyLarge,
                                color = scheme.onSurfaceVariant)
                        } else {
                            val primary = model.explanation?.primary
                            Text(primary?.let { reasonName(it, model) } ?: "Restricted by an active rule",
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.titleLarge, color = scheme.primary)
                            primary?.untilMs?.let {
                                Text("This rule ends ${formatEnd(context, it)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                val secondary = model.explanation?.secondary.orEmpty().take(12)
                if (secondary.isNotEmpty()) {
                    Text("Other rules", style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurfaceVariant)
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = scheme.surfaceVariant,
                        contentColor = scheme.onSurface,
                        border = BorderStroke(1.dp, scheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            secondary.forEachIndexed { index, reason ->
                                if (index > 0) HorizontalDivider(color = scheme.outlineVariant)
                                val end = reason.untilMs?.let { " · ends ${formatEnd(context, it)}" }.orEmpty()
                                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(reasonName(reason, model), style = MaterialTheme.typography.bodyMedium)
                                    Text("${reason.state.name.lowercase()}$end",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = scheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                Text("Time here doesn’t count toward your limits. The app is paused in the background.",
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            HorizontalDivider(color = scheme.outlineVariant)
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ExitControls(model, onExit)
            }
        }
    }
}

@Composable
private fun ExitControls(model: BlockOverlayModel, onExit: (BlockExit) -> Unit) {
    if (model.retry) {
        Text("Couldn’t leave the app. Try again.",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
    val shape = RoundedCornerShape(18.dp)
    val size = Modifier.fillMaxWidth().heightIn(min = 56.dp)
    Button(
        onClick = { onExit(BlockExit.Home) },
        modifier = size,
        enabled = !model.leaving,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        )
    ) {
        Icon(Icons.Rounded.Home, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Go to Home", style = MaterialTheme.typography.titleMedium)
    }
    OutlinedButton(
        onClick = { onExit(BlockExit.Focus) },
        modifier = size,
        enabled = !model.leaving,
        shape = shape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Open Focus", style = MaterialTheme.typography.titleMedium)
    }
}

private fun reasonName(reason: BlockReason, model: BlockOverlayModel): String {
    val target = reason.target?.let { model.names[it] ?: if (it == model.target) model.displayName else it }
    return listOf(reason.kind, reason.detail, target.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
}

private fun formatEnd(context: Context, end: Long): String {
    val date = Date(end)
    return "${DateFormat.getMediumDateFormat(context).format(date)} · ${DateFormat.getTimeFormat(context).format(date)}"
}
