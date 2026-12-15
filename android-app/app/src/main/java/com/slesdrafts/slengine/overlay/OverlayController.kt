package com.slesdrafts.slengine.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import com.slesdrafts.slengine.live.LiveStatus
import com.slesdrafts.slengine.live.LiveStatusBus

/**
 * Floating window above Brawl Stars ("display over other apps"). Hosts one [OverlayRenderer]
 * and keeps it inside the screen. Phase 1 shows the live status; the full draft board
 * (`FloatingPiPController.swift`) follows in phase 5.
 */
class OverlayController(
    private val context: Context,
    private val onCloseRequested: () -> Unit,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density
    private val renderer = OverlayRenderer(context).apply {
        onDrag = { dx, dy -> moveBy(dx, dy) }
        onClose = { onCloseRequested() }
        onToggleSize = { applySize(); clamp(); update() }
        onStash = { stash() }
        onUnstash = { unstash() }
        onDragEnd = { totalDx ->
            // Flicking the card into the left edge tucks it away (iPad PiP gesture).
            if (!stashed && params.x <= dp(2) && totalDx < -dp(STASH_DRAG_DP)) stash()
        }
    }
    private val stashed: Boolean get() = renderer.stashed
    private var restoreX = 0
    private val statusListener: (LiveStatus) -> Unit = { renderer.status = it }

    private val params = WindowManager.LayoutParams(
        0, 0,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // Never takes focus; touches outside the card go straight to the game.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = dp(MARGIN_DP)
        y = dp(MARGIN_DP)
        // Let the tab sit flush with the edge even next to a camera cutout.
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    val isShowing: Boolean get() = renderer.isAttachedToWindow

    fun show() {
        if (isShowing || !Settings.canDrawOverlays(context)) return
        // Every live start begins open in the top-left corner.
        renderer.stashed = false
        params.x = dp(MARGIN_DP)
        params.y = dp(MARGIN_DP)
        applySize()
        clamp()
        windowManager.addView(renderer, params)
        LiveStatusBus.observe(statusListener)
    }

    fun hide() {
        LiveStatusBus.remove(statusListener)
        if (isShowing) windowManager.removeViewImmediate(renderer)
    }

    fun onConfigurationChanged() {
        if (!isShowing) return
        applySize()
        clamp()
        update()
    }

    private fun stash() {
        if (stashed) return
        restoreX = params.x
        renderer.stashed = true
        applySize()
        params.x = 0
        clamp()
        update()
    }

    private fun unstash() {
        if (!stashed) return
        renderer.stashed = false
        applySize()
        params.x = maxOf(dp(MARGIN_DP), restoreX)
        clamp()
        update()
    }

    private fun applySize() {
        if (stashed) {
            params.width = dp(STASH_W_DP)
            params.height = dp(STASH_H_DP)
            return
        }
        params.width = dp(if (renderer.compact) COMPACT_W_DP else FULL_W_DP)
        params.height = dp(if (renderer.compact) COMPACT_H_DP else FULL_H_DP)
    }

    private fun moveBy(dx: Float, dy: Float) {
        params.x += dx.toInt()
        params.y += dy.toInt()
        clamp()
        update()
    }

    private fun clamp() {
        val dm = context.resources.displayMetrics
        if (stashed) params.x = 0
        params.x = params.x.coerceIn(0, maxOf(0, dm.widthPixels - params.width))
        params.y = params.y.coerceIn(0, maxOf(0, dm.heightPixels - params.height))
    }

    private fun update() {
        if (isShowing) windowManager.updateViewLayout(renderer, params)
    }

    private fun dp(v: Int): Int = (v * density).toInt()

    companion object {
        const val FULL_W_DP = 300
        const val FULL_H_DP = 96
        const val COMPACT_W_DP = 220
        const val COMPACT_H_DP = 40
        const val STASH_W_DP = 22
        const val STASH_H_DP = 64
        const val MARGIN_DP = 12
        private const val STASH_DRAG_DP = 48
    }
}
