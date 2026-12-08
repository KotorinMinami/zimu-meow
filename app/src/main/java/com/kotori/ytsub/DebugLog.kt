package com.kotori.ytsub

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 界面上的「运行日志」：任意线程可写，主线程汇总，保留最近 40 行。 */
object DebugLog {
    private const val MAX_LINES = 40
    private val main = Handler(Looper.getMainLooper())
    private val lines = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    var listener: (() -> Unit)? = null

    fun log(message: String) {
        Log.i("YtSub", message)
        main.post {
            lines.addLast("${timeFormat.format(Date())} $message")
            while (lines.size > MAX_LINES) lines.removeFirst()
            listener?.invoke()
        }
    }

    fun clear() = main.post {
        lines.clear()
        listener?.invoke()
    }

    fun text(): String = lines.joinToString("\n")
}

/** 把两个 elapsedRealtime 时刻之差格式化为秒；[t] 未记录时显示「-」。 */
internal fun secs(t: Long, t0: Long): String =
    if (t <= 0L) "-" else String.format(Locale.US, "%.2fs", (t - t0) / 1000.0)
