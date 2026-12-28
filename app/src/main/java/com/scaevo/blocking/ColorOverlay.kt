package com.scaevo.blocking

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams

/** A single static color layer. No focus, touch interception, screenshots or frame loop. */
internal class ColorOverlay(private val service: AccessibilityService) {
    private val windows = requireNotNull(service.getSystemService(WindowManager::class.java))
    private var view: View? = null
    private var pane: Pane? = null
    private var color: Int? = null

    fun show(filter: ColorFilter?, bounds: Pane?) {
        if (filter == null) return hide()
        if (view != null && pane == bounds && color == filter.argb) return
        if (pane != bounds) hide()
        val existing = view
        if (existing != null) {
            existing.setBackgroundColor(filter.argb)
            color = filter.argb
            return
        }
        val layer = View(service).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setBackgroundColor(filter.argb)
        }
        val params = LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            title = "Scaevo color"
            windowAnimations = 0
            if (bounds != null && Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(0)
                flags = flags or LayoutParams.FLAG_LAYOUT_IN_SCREEN
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                gravity = Gravity.TOP or Gravity.LEFT
                x = bounds.left
                y = bounds.top
                width = bounds.right - bounds.left
                height = bounds.bottom - bounds.top
            }
        }
        try {
            windows.addView(layer, params)
            view = layer
            color = filter.argb
            pane = bounds
        } catch (failure: RuntimeException) {
            // An optional effect must never interrupt blocking or its next scheduled wake.
            Log.w("ScaevoBlocking", "Color layer unavailable", failure)
        }
    }

    fun hide() {
        val layer = view ?: return
        view = null
        color = null
        pane = null
        try {
            windows.removeViewImmediate(layer)
        } catch (_: IllegalArgumentException) {
            // WindowManager already removed the layer on disconnect.
        }
    }
}
