package com.kotori.ytsub

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * 演示时钟：按内置字幕时间轴推进，驱动 [SubtitleSession] 显示字幕。
 *
 * - 模拟翻译：预置译文 + 模拟首 token 延迟与逐 token 输出，不联网；
 * - 大模型翻译：实时调用 OpenAI 兼容接口，可选预翻译后几句。
 */
object DemoPlayer {

    enum class Mode { SIMULATED, LLM }

    private const val TICK_MS = 50L
    private const val LOOKAHEAD = 3

    private val handler = Handler(Looper.getMainLooper())
    private var session: SubtitleSession? = null
    private var mode = Mode.SIMULATED
    private var llmConfig: LlmConfig? = null
    private var prefetch = false
    private var loop = false
    private var startUptime = 0L

    var isPlaying = false
        private set

    var onStateChanged: ((Boolean) -> Unit)? = null

    fun startSimulated(loop: Boolean) = start(Mode.SIMULATED, null, prefetch = false, loop = loop)

    /** [prefetch] 为 true 时提前翻译后 3 句；false 时每句到点才开始翻译（纯流式）。 */
    fun startLlm(config: LlmConfig, prefetch: Boolean, loop: Boolean) = start(Mode.LLM, config, prefetch, loop)

    fun stop() {
        handler.removeCallbacks(tick)
        session?.release()
        session = null
        if (isPlaying) setPlaying(false)
    }

    private fun start(mode: Mode, config: LlmConfig?, prefetch: Boolean, loop: Boolean) {
        stop()
        LlmProbe.cancel()
        this.mode = mode
        this.llmConfig = config
        this.prefetch = prefetch
        this.loop = loop
        setPlaying(true)
        DebugLog.log(
            if (mode == Mode.LLM) "大模型演示开始：${config?.model} · 预翻译${if (prefetch) "开" else "关"}" else "模拟演示开始",
        )
        newRound(freshTranslator = true)
    }

    /** 新一轮播放。大模型模式循环时沿用已有译文（不重复花 token）；模拟模式每轮重新流式一遍。 */
    private fun newRound(freshTranslator: Boolean) {
        if (freshTranslator || mode == Mode.SIMULATED) {
            session?.release()
            val translator: Translator = when (mode) {
                Mode.SIMULATED -> SimulatedTranslator(CUES)
                Mode.LLM -> LlmTranslator(CUES, requireNotNull(llmConfig))
            }
            session = SubtitleSession(CUES, translator, lookahead = if (prefetch) LOOKAHEAD else 0)
        }
        startUptime = SystemClock.uptimeMillis() + 300
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            val s = session ?: return
            val t = SystemClock.uptimeMillis() - startUptime
            if (t > CUES.last().endMs + 1500) {
                if (loop) newRound(freshTranslator = false) else stop()
                return
            }
            s.onTime(t)
            handler.postDelayed(this, TICK_MS)
        }
    }

    private fun setPlaying(playing: Boolean) {
        isPlaying = playing
        onStateChanged?.invoke(playing)
    }

    val CUES = listOf(
        Cue(0, 3200, "Hi everyone, welcome back to the channel.", "大家好，欢迎回到我的频道。"),
        Cue(3400, 7000, "Today we're going to talk about how live captions actually work.", "今天我们来聊聊实时字幕到底是怎么做出来的。"),
        Cue(7200, 11000, "First, the video player loads a timed text track from the server.", "首先，播放器会从服务器加载一条带时间轴的字幕轨道。"),
        Cue(11200, 15000, "Each line has a start time, an end time, and the text itself.", "每一行字幕都包含开始时间、结束时间和文本内容。"),
        Cue(15200, 19400, "Then a language model translates each line, token by token.", "接着，大语言模型会逐个 token 地翻译每一行字幕。"),
        Cue(19600, 23600, "Because the output is streamed, you can start reading right away.", "因为输出是流式的，你可以第一时间开始阅读。"),
        Cue(23800, 27600, "The overlay sits on top of any app, even in full screen.", "悬浮字幕层显示在所有应用之上，全屏播放时也不例外。"),
        Cue(
            27800, 33500,
            "Some sentences are much longer than others, so the subtitle box has to wrap the text across two or even three lines without jumping around.",
            "有些句子比其他句子长得多，所以字幕框需要把文字自动换成两行甚至三行，同时尽量不要来回跳动。",
        ),
        Cue(33700, 37500, "You can drag it up or down so it never covers the controls.", "你可以上下拖动字幕条，避免挡住播放控件。"),
        Cue(37700, 41500, "If the text looks too small, just make the font bigger in settings.", "如果觉得字太小，可以在设置里调大字号。"),
        Cue(41700, 45500, "That's it for today. Thanks for watching, and see you next time!", "今天就到这里，感谢观看，我们下次再见！"),
    )
}
