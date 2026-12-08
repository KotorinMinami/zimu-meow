package com.kotori.ytsub

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * 内置浏览器右侧的两颗网页翻译小按钮：
 * 「译」开关整页翻译（长按切换双语 / 只看译文），「👆」点选翻译（指哪打哪）。
 * 按住任意一颗可以上下拖动，松手记住位置。
 */
class PageTrButtons(
    private val context: Context,
    onFullPage: () -> Unit,
    onMode: () -> Unit,
    onPick: () -> Unit,
) {
    private val density = context.resources.displayMetrics.density
    private val fullButton = round("译", "整页翻译（长按切换双语 / 只看译文）", onFullPage, onMode)
    private val pickButton = round("👆", "点选翻译：点哪段翻哪段", onPick, null)

    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipToPadding = false
        setPadding(dp(4), dp(4), dp(4), dp(4))
        addView(fullButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        addView(pickButton, LinearLayout.LayoutParams(dp(44), dp(44)).apply { topMargin = dp(10) })
        alpha = 0.94f
    }

    fun layoutParams() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
        Gravity.TOP or Gravity.END,
    ).apply { marginEnd = dp(6) }

    /** 第一次放到大约 45% 高度；之后用拖过的位置。父布局量好尺寸后调用。 */
    fun restorePosition(parentHeight: Int) {
        val saved = PageTrSettings.buttonsY(context)
        view.translationY = clampY(if (saved >= 0) saved else parentHeight * 0.45f, parentHeight)
    }

    fun render(state: PageTranslator.State) {
        style(fullButton, state.fullPage)
        style(pickButton, state.pick)
        fullButton.text = if (state.onlyTranslation) "中" else "译"
    }

    private fun style(b: TextView, on: Boolean) {
        b.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (on) {
                colors = intArrayOf(0xFFFF8DB5.toInt(), 0xFFF2638F.toInt())
                orientation = GradientDrawable.Orientation.TL_BR
                setStroke(dp(2), Color.WHITE)
            } else {
                setColor(0xF2FFFFFF.toInt())
                setStroke(dp(2), 0xFFFFB3CB.toInt())
            }
        }
        b.setTextColor(if (on) Color.WHITE else 0xFFF2638F.toInt())
        b.isSelected = on
    }

    private fun round(label: String, description: String, onTap: () -> Unit, onLong: (() -> Unit)?) =
        TextView(context).apply {
            text = label
            contentDescription = description
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            elevation = 6 * density
            setOnClickListener { onTap() }
            if (onLong != null) setOnLongClickListener { onLong(); true }
            setOnTouchListener(DragOrTap())
        }

    private fun clampY(y: Float, parentHeight: Int): Float {
        val max = (parentHeight - view.height.coerceAtLeast(dp(108)) - dp(8)).coerceAtLeast(0)
        return y.coerceIn(dp(8).toFloat(), max.toFloat().coerceAtLeast(dp(8).toFloat()))
    }

    private fun dp(v: Int) = (v * density + 0.5f).toInt()

    /** 拖动整组按钮；没拖动就当点击 / 长按（交给 performClick / performLongClick，读屏也能用）。 */
    private inner class DragOrTap : View.OnTouchListener {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downRawY = 0f
        private var startY = 0f
        private var dragging = false
        private var longFired = false
        private var target: View? = null
        private val longPress = Runnable {
            target?.let {
                longFired = true
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                it.performLongClick()
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    target = v
                    downRawY = e.rawY
                    startY = view.translationY
                    dragging = false
                    longFired = false
                    v.isPressed = true
                    if (v.isLongClickable) v.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - downRawY
                    if (!dragging && abs(dy) > slop) {
                        dragging = true
                        v.removeCallbacks(longPress)
                        v.isPressed = false
                    }
                    if (dragging) view.translationY = clampY(startY + dy, (view.parent as View).height)
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(longPress)
                    v.isPressed = false
                    if (dragging) PageTrSettings.setButtonsY(context, view.translationY)
                    else if (!longFired) v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPress)
                    v.isPressed = false
                }
            }
            return true
        }
    }
}
