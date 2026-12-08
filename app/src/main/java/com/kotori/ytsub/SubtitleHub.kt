package com.kotori.ytsub

import android.os.Handler
import android.os.Looper

/**
 * 进程内字幕总线。
 *
 * 所有字幕来源（模拟演示 / adb 推送 / 之后的大模型翻译）都往这里写，
 * 所有显示端（无障碍悬浮层 / App 内预览）都从这里订阅。
 * 任意线程都可调用，内部统一切到主线程分发。
 */
object SubtitleHub {

    /** 当前显示的一条字幕；[streaming] 为 true 表示译文仍在流式追加中。 */
    data class Line(val source: String, val translation: String, val streaming: Boolean)

    interface Sink {
        fun onSubtitle(line: Line?)
        fun onStyleChanged() {}
    }

    private val main = Handler(Looper.getMainLooper())
    private val sinks = LinkedHashSet<Sink>() // 仅主线程访问

    @Volatile
    var current: Line? = null
        private set

    fun addSink(sink: Sink) = onMain {
        sinks += sink
        sink.onSubtitle(current)
    }

    fun removeSink(sink: Sink) = onMain { sinks -= sink }

    /** 开始一条新字幕（替换当前字幕）。 */
    fun show(source: String, translation: String = "", streaming: Boolean = false) =
        onMain { publish(Line(source, translation, streaming)) }

    /** 向当前字幕的译文追加一段流式输出。 */
    fun append(delta: String) = onMain {
        val cur = current ?: Line("", "", true)
        publish(cur.copy(translation = cur.translation + delta, streaming = true))
    }

    /** 当前字幕的流式输出结束。 */
    fun finish() = onMain { current?.let { publish(it.copy(streaming = false)) } }

    fun clear() = onMain { publish(null) }

    fun notifyStyleChanged() = onMain { sinks.toList().forEach { it.onStyleChanged() } }

    private fun publish(line: Line?) {
        current = line
        sinks.toList().forEach { it.onSubtitle(line) }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() === Looper.getMainLooper()) block() else main.post(block)
    }
}
