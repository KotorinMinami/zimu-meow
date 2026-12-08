package com.kotori.ytsub

import android.content.Context

/** 字幕样式与悬浮层位置的持久化设置。 */
object SubtitleStyle {
    const val MIN_TEXT_SP = 14
    const val MAX_TEXT_SP = 32

    private const val PREFS = "subtitle_style"
    private const val KEY_TEXT_SP = "text_sp"
    private const val KEY_SHOW_SOURCE = "show_source"
    private const val KEY_CAT_EARS = "cat_ears"
    private const val KEY_OVERLAY_Y_PORTRAIT = "overlay_y_portrait"
    private const val KEY_OVERLAY_Y_LANDSCAPE = "overlay_y_landscape"

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun textSp(ctx: Context): Int =
        prefs(ctx).getInt(KEY_TEXT_SP, 20).coerceIn(MIN_TEXT_SP, MAX_TEXT_SP)

    fun setTextSp(ctx: Context, sp: Int) = prefs(ctx).edit().putInt(KEY_TEXT_SP, sp).apply()

    fun showSource(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SHOW_SOURCE, true)

    fun setShowSource(ctx: Context, show: Boolean) =
        prefs(ctx).edit().putBoolean(KEY_SHOW_SOURCE, show).apply()

    fun catEars(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_CAT_EARS, true)

    fun setCatEars(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean(KEY_CAT_EARS, on).apply()

    /** 悬浮层距屏幕底部的偏移（px），横竖屏分别记忆；-1 表示还没拖动过。 */
    fun overlayY(ctx: Context, landscape: Boolean): Int = prefs(ctx).getInt(yKey(landscape), -1)

    fun setOverlayY(ctx: Context, landscape: Boolean, y: Int) =
        prefs(ctx).edit().putInt(yKey(landscape), y).apply()

    private fun yKey(landscape: Boolean) = if (landscape) KEY_OVERLAY_Y_LANDSCAPE else KEY_OVERLAY_Y_PORTRAIT
}
