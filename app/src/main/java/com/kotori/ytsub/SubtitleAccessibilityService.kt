package com.kotori.ytsub

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * 无障碍服务本身不读取任何屏幕内容，只用来获得 TYPE_ACCESSIBILITY_OVERLAY 窗口：
 * 这种窗口不需要「悬浮窗」权限，层级高于普通应用（包括全屏视频），用来显示字幕。
 */
class SubtitleAccessibilityService : AccessibilityService(), SubtitleHub.Sink {

    companion object {
        private const val TAG = "YtSubOverlay"

        @Volatile
        var isRunning = false
            private set
    }

    private var windowManager: WindowManager? = null
    private var overlay: SubtitleView? = null
    private val params = WindowManager.LayoutParams()

    override fun onServiceConnected() {
        super.onServiceConnected()
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = SubtitleView(this)
        params.apply {
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            format = PixelFormat.TRANSLUCENT
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            width = overlayWidth()
            height = WindowManager.LayoutParams.WRAP_CONTENT
            y = savedY()
        }
        view.setOnTouchListener(DragToMove())
        try {
            wm.addView(view, params)
        } catch (e: RuntimeException) {
            HealthLog.add(this, "悬浮窗创建失败：${e.message}")
            return
        }
        windowManager = wm
        overlay = view
        isRunning = true
        HealthLog.add(this, "悬浮层服务已连接")
        SubtitleHub.addSink(this)
        OverlayPlacement.listener = { applyPlacement() }
        applyPlacement()
        Log.i(TAG, "overlay attached, width=${params.width} y=${params.y}")
    }

    override fun onSubtitle(line: SubtitleHub.Line?) {
        overlay?.bind(line)
    }

    override fun onStyleChanged() {
        overlay?.apply {
            applyStyle()
            bind(SubtitleHub.current)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val view = overlay ?: return
        params.width = overlayWidth()
        applyPlacement()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        tearDown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        tearDown()
        super.onDestroy()
    }

    /** 有锚点时顶边贴锚点（gravity=TOP），否则用保存的位置（gravity=BOTTOM）。 */
    private fun applyPlacement() {
        val view = overlay ?: return
        val anchor = OverlayPlacement.anchorTop
        if (anchor != null) {
            params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            params.y = anchor
        } else {
            params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            params.y = savedY()
        }
        runCatching { windowManager?.updateViewLayout(view, params) }
    }

    private fun tearDown() {
        if (isRunning) HealthLog.add(this, "悬浮层服务断开")
        isRunning = false
        OverlayPlacement.listener = null
        SubtitleHub.removeSink(this)
        overlay?.let { runCatching { windowManager?.removeView(it) } }
        overlay = null
    }

    /** 竖屏几乎占满宽度；横屏（全屏看视频）收窄一些，便于阅读。 */
    private fun overlayWidth(): Int {
        val ratio = if (isLandscape()) 0.72f else 0.94f
        return (resources.displayMetrics.widthPixels * ratio).toInt()
    }

    private fun isLandscape(): Boolean = resources.displayMetrics.let { it.widthPixels > it.heightPixels }

    /** 横竖屏分别记忆位置；默认竖屏离底部 120dp，横屏（全屏看视频）贴近底部 24dp。 */
    private fun savedY(): Int {
        val landscape = isLandscape()
        val saved = SubtitleStyle.overlayY(this, landscape)
        return clampY(if (saved >= 0) saved else dp(if (landscape) 24 else 120))
    }

    private fun clampY(y: Int): Int =
        y.coerceIn(0, (resources.displayMetrics.heightPixels - dp(80)).coerceAtLeast(0))

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    /** 按住字幕条上下拖动，松手后记住位置。 */
    private inner class DragToMove : View.OnTouchListener {
        private var downRawY = 0f
        private var downY = 0

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = e.rawY
                    downY = params.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (e.rawY - downRawY).toInt()
                    // gravity=BOTTOM 时 y 是距底部的距离（手指上移 y 变大）；锚定时 gravity=TOP，方向相反
                    params.y = if (OverlayPlacement.anchorTop != null) (downY + dy).coerceAtLeast(0) else clampY(downY - dy)
                    runCatching { windowManager?.updateViewLayout(v, params) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    // 锚定位置是临时的，不保存
                    if (OverlayPlacement.anchorTop == null) {
                        SubtitleStyle.setOverlayY(this@SubtitleAccessibilityService, isLandscape(), params.y)
                    }
            }
            return true
        }
    }
}
