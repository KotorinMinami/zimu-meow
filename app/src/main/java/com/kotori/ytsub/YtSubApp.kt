package com.kotori.ytsub

import android.app.Application

class YtSubApp : Application() {
    override fun onCreate() {
        super.onCreate()
        HealthLog.add(this, "进程启动")
        // 记下崩溃原因再交给系统处理：App 崩溃会连带无障碍服务一起退出
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                HealthLog.add(this, "崩溃：${e.javaClass.simpleName}: ${e.message?.take(120)} @ ${e.stackTrace.firstOrNull()}")
            }
            previous?.uncaughtException(thread, e)
        }
    }
}
