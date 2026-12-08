package com.kotori.ytsub

/**
 * 把「播放时间」映射成「该显示哪条字幕」，并驱动翻译器提前翻译后面几条。
 *
 * 时间来源现在是演示时钟，以后换成 YouTube 播放器的 currentTime：
 * 暂停 / 拖动进度都只是 [onTime] 收到的时间变了，不需要额外处理。只在主线程使用。
 */
class SubtitleSession(
    private val cues: List<Cue>, // 按 startMs 升序
    private val translator: Translator,
    private val lookahead: Int,
) : Translator.Listener {

    private var active = -1

    init {
        translator.listener = this
    }

    fun onTime(ms: Long) {
        val started = lastStartedAt(ms)
        val idx = if (started >= 0 && ms < displayEnd(started)) started else -1
        if (idx != active) {
            active = idx
            if (idx < 0) {
                SubtitleHub.clear()
            } else {
                translator.request(idx)
                val st = translator.state(idx)
                val text = if (st.status == Translator.Status.ERROR) "⚠ ${st.error}" else st.text.toString()
                val streaming = st.status == Translator.Status.PENDING || st.status == Translator.Status.RUNNING
                SubtitleHub.show(cues[idx].source, text, streaming)
            }
        }
        val next = started + 1
        for (i in next until minOf(next + lookahead, cues.size)) translator.request(i)
    }

    fun release() {
        translator.listener = null
        translator.shutdown()
        if (active >= 0) SubtitleHub.clear()
        active = -1
    }

    /** 悬浮层被外部清掉后（切到后台、广告），让下一次 [onTime] 重新显示当前字幕。 */
    fun resetDisplay() {
        active = -1
    }

    override fun onDelta(index: Int, delta: String) {
        if (index == active) SubtitleHub.append(delta)
    }

    override fun onDone(index: Int) {
        if (index == active) SubtitleHub.finish()
    }

    override fun onError(index: Int, message: String) {
        if (index == active) SubtitleHub.show(cues[index].source, "⚠ $message")
    }

    /** 最后一条 startMs <= ms 的字幕下标，没有则 -1。 */
    private fun lastStartedAt(ms: Long): Int {
        var lo = 0
        var hi = cues.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= ms) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    /** 与下一条间隔很短时一直显示到下一条开始，避免两句之间闪一下。 */
    private fun displayEnd(i: Int): Long {
        val end = cues[i].endMs
        val nextStart = cues.getOrNull(i + 1)?.startMs ?: return end
        return if (nextStart - end in 0L..GAP_BRIDGE_MS) nextStart else end
    }

    private companion object {
        const val GAP_BRIDGE_MS = 1000L
    }
}
