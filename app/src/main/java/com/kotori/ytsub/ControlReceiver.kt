package com.kotori.ytsub

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 调试用：电脑经 adb 推送字幕，验证「外部来源 → 流式显示」链路。
 * Manifest 里要求发送方持有 DUMP 权限，只有 adb shell / 系统能发，普通 App 无法伪造字幕。
 *
 *   adb shell am broadcast -n com.kotori.ytsub/.ControlReceiver --es cmd begin --es src 'Hello'
 *   adb shell am broadcast -n com.kotori.ytsub/.ControlReceiver --es cmd append --es zh '你好'
 *   adb shell am broadcast -n com.kotori.ytsub/.ControlReceiver --es cmd finish
 */
class ControlReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val cmd = intent.getStringExtra("cmd")
        val src = intent.getStringExtra("src").orEmpty()
        val zh = intent.getStringExtra("zh").orEmpty()
        when (cmd) {
            "show" -> SubtitleHub.show(src, zh)
            "begin" -> SubtitleHub.show(src, zh, streaming = true)
            "append" -> SubtitleHub.append(zh)
            "finish" -> SubtitleHub.finish()
            "clear" -> {
                DemoPlayer.stop()
                SubtitleHub.clear()
            }
            "demo" -> {
                val loop = intent.getBooleanExtra("loop", false)
                if (intent.getStringExtra("mode") == "llm") {
                    DemoPlayer.startLlm(LlmConfig.load(context), intent.getBooleanExtra("prefetch", true), loop)
                } else {
                    DemoPlayer.startSimulated(loop)
                }
            }
            "stop" -> {
                DemoPlayer.stop()
                LlmProbe.cancel()
            }
            "config" -> {
                val old = LlmConfig.load(context)
                LlmConfig.save(
                    context,
                    old.copy(
                        baseUrl = intent.getStringExtra("base_url") ?: old.baseUrl,
                        apiKey = intent.getStringExtra("api_key") ?: old.apiKey,
                        model = intent.getStringExtra("model") ?: old.model,
                        disableThinking = if (intent.hasExtra("no_think")) intent.getBooleanExtra("no_think", true) else old.disableThinking,
                        targetLanguage = intent.getStringExtra("lang") ?: old.targetLanguage,
                        subtitlePrompt = intent.getStringExtra("sub_prompt") ?: old.subtitlePrompt,
                        pagePrompt = intent.getStringExtra("page_prompt") ?: old.pagePrompt,
                        extraBody = intent.getStringExtra("extra_body") ?: old.extraBody,
                    ),
                )
            }
            "translate" -> LlmProbe.translate(LlmConfig.load(context), src)
            else -> Log.w(TAG, "unknown cmd: $cmd")
        }
        Log.d(TAG, "cmd=$cmd overlay=${SubtitleAccessibilityService.isRunning}")
    }

    private companion object {
        const val TAG = "YtSubControl"
    }
}
