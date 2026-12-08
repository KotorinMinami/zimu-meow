package com.kotori.ytsub

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 稳定性记录（持久化）：进程启动、悬浮层服务连接 / 断开、崩溃、渲染进程退出、自动恢复。
 * 用来排查「无障碍掉了」到底是被杀、崩溃还是被系统关掉。最多保留 30 条。
 */
object HealthLog {
    private const val PREFS = "health_log"
    private const val KEY = "events"
    private const val MAX = 30

    @Synchronized
    fun add(ctx: Context, event: String) {
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
        val lines = p.getString(KEY, "").orEmpty().lines().filter { it.isNotBlank() }.takeLast(MAX - 1) + "$time $event"
        p.edit().putString(KEY, lines.joinToString("\n")).commit() // commit：崩溃前也能落盘
    }

    fun text(ctx: Context): String =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
}
