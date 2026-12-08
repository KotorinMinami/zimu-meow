package com.kotori.ytsub

/**
 * 悬浮层的临时锚点：内置浏览器竖屏看视频时，让字幕条贴在视频正下方。
 * [anchorTop] 为 null 时用用户拖动保存的位置。只在主线程使用。
 */
object OverlayPlacement {
    /** 字幕条顶边在屏幕上的 y 坐标（px）。 */
    var anchorTop: Int? = null
        private set

    var listener: (() -> Unit)? = null

    fun anchor(top: Int?) {
        if (top == anchorTop) return
        anchorTop = top
        listener?.invoke()
    }
}
