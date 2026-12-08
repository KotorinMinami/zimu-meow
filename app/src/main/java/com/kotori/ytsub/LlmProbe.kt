package com.kotori.ytsub

import android.os.SystemClock
import kotlin.concurrent.thread

/** 「测试翻译」：用当前配置把一句话流式翻译到悬浮层，并记录首字延迟和总耗时。只在主线程调用。 */
object LlmProbe {

    @Volatile
    private var current: OpenAiCompatClient.Call? = null

    fun translate(config: LlmConfig, source: String) {
        DemoPlayer.stop()
        cancel()
        val call = OpenAiCompatClient.Call()
        current = call
        SubtitleHub.show(source, "", streaming = true)
        DebugLog.log("测试翻译 → ${config.endpoint()} · ${config.model}")
        thread(name = "llm-probe", isDaemon = true) {
            val t0 = SystemClock.elapsedRealtime()
            var firstAt = 0L
            val cleaner = DeltaCleaner()
            try {
                OpenAiCompatClient(config).streamChat(call, Prompts.subtitleMessages(config, source)) { raw ->
                    val delta = cleaner.feed(raw)
                    if (delta.isNotEmpty() && !call.isCancelled) {
                        if (firstAt == 0L) firstAt = SystemClock.elapsedRealtime()
                        SubtitleHub.append(delta)
                    }
                }
                if (!call.isCancelled) {
                    SubtitleHub.finish()
                    DebugLog.log("测试翻译完成：首字 ${secs(firstAt, t0)} · 总计 ${secs(SystemClock.elapsedRealtime(), t0)}")
                }
            } catch (e: Exception) {
                if (!call.isCancelled) {
                    val msg = e.message ?: e.javaClass.simpleName
                    SubtitleHub.show(source, "⚠ $msg")
                    DebugLog.log("测试翻译失败：$msg")
                }
            }
        }
    }

    fun cancel() {
        current?.cancel()
        current = null
    }
}
