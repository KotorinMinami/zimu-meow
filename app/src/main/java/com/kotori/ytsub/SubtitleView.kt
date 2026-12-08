package com.kotori.ytsub

import android.content.Context
import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** 双语字幕条：上面中文译文（大字），下面英文原文（小字），可选小猫耳。悬浮层和 App 内预览共用。 */
class SubtitleView(context: Context) : LinearLayout(context) {

    /** 不为 null 时，没有字幕也保持可见并显示这段占位文字（用于 App 内预览）。 */
    var placeholder: String? = null
        set(value) {
            field = value
            bind(SubtitleHub.current)
        }

    private val translationView = TextView(context)
    private val sourceView = TextView(context)
    private val bubble = CatBubbleDrawable(resources.displayMetrics.density)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = bubble
        translationView.apply {
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setShadowLayer(3f, 0f, 1f, 0xFF1A1020.toInt())
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        sourceView.apply {
            setTextColor(0xFFFFD0E1.toInt())
            gravity = Gravity.CENTER
        }
        addView(translationView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(
            sourceView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) },
        )
        applyStyle()
        bind(null)
    }

    fun applyStyle() {
        val sp = SubtitleStyle.textSp(context).toFloat()
        translationView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        sourceView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * 0.7f)
        bubble.ears = SubtitleStyle.catEars(context)
        setPadding(dp(16), dp(8) + if (bubble.ears) bubble.earHeight else 0, dp(16), dp(9))
    }

    fun bind(line: SubtitleHub.Line?) {
        val zh: CharSequence = when {
            line == null -> ""
            line.streaming -> withCursor(line.translation)
            else -> line.translation
        }
        val src = line?.source?.takeIf { SubtitleStyle.showSource(context) }.orEmpty()

        if (zh.isEmpty() && src.isEmpty()) {
            val ph = placeholder
            if (ph == null) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                setLine(translationView, ph)
                translationView.alpha = 0.45f
                setLine(sourceView, "")
            }
            return
        }
        visibility = View.VISIBLE
        translationView.alpha = 1f
        setLine(translationView, zh)
        setLine(sourceView, src)
    }

    /** 流式输出中：末尾加一个粉色光标。 */
    private fun withCursor(text: String) = SpannableString(text + CURSOR).apply {
        setSpan(ForegroundColorSpan(CURSOR_COLOR), text.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun setLine(tv: TextView, text: CharSequence) {
        tv.text = text
        tv.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val CURSOR = "▍"
        const val CURSOR_COLOR = 0xFFFF8DB5.toInt()
    }
}
