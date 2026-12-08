package com.kotori.ytsub

import android.content.Context
import android.net.Uri
import org.json.JSONObject

/**
 * 把网页注入脚本上报的事件（视频切换 / 字幕内容 / 播放时间 / 广告）接到字幕会话上。只在主线程使用。
 */
class YouTubeSubtitleController(private val context: Context) {

    /** 状态文字（显示在浏览器右下角），空字符串表示隐藏。 */
    var onStatus: ((String) -> Unit)? = null

    /** 播放器在页面中的底边（CSS px）和 devicePixelRatio；看不到播放器时为 null。 */
    var onPlayerRect: ((bottomCss: Float?, dpr: Float) -> Unit)? = null

    private var videoId: String? = null
    private var trackKey: String? = null
    private var session: SubtitleSession? = null
    private var baseStatus = ""
    private var inAd = false
    private var paused = false

    fun onMessage(json: String?) {
        val msg = runCatching { JSONObject(json.orEmpty()) }.getOrNull() ?: return
        when (msg.optString("type")) {
            "video" -> onVideo(msg.str("videoId"))
            "captions" -> onCaptions(msg.str("videoId"), msg.optString("url"), msg.optString("body"))
            "time" -> if (!paused && !inAd && msg.str("videoId") == videoId) session?.onTime(msg.optLong("ms"))
            "ad" -> if (msg.str("videoId") == videoId) onAd(msg.optBoolean("ad"))
            "nocaptions" -> if (msg.str("videoId") == videoId && session == null) setStatus("这个视频没有字幕 (´･ω･`)")
            "log" -> DebugLog.log("[页面] ${msg.optString("msg")}")
            "rect" -> onPlayerRect?.invoke(
                if (msg.optBoolean("visible")) msg.optDouble("bottom").toFloat() else null,
                msg.optDouble("dpr", 1.0).toFloat(),
            )
        }
    }

    /** 页面离开了 YouTube（注入脚本不再运行）。 */
    fun leaveVideo() = onVideo(null)

    fun onResume() {
        paused = false
        session?.resetDisplay()
    }

    fun onPause() {
        paused = true
        SubtitleHub.clear()
        session?.resetDisplay()
    }

    fun release() {
        session?.release()
        session = null
        SubtitleHub.clear()
    }

    private fun onVideo(id: String?) {
        if (id == videoId) return
        videoId = id
        trackKey = null
        inAd = false
        session?.release()
        session = null
        SubtitleHub.clear()
        setStatus(if (id == null) "" else "字幕喵在找字幕…")
        if (id != null) DebugLog.log("打开视频 $id")
    }

    private fun onCaptions(id: String?, url: String, body: String) {
        if (id == null || id != videoId) return
        val uri = Uri.parse(url)
        if (uri.getQueryParameter("tlang") != null) return // YouTube 自带的机翻轨道，不用
        val lang = uri.getQueryParameter("lang").orEmpty()
        val asr = uri.getQueryParameter("kind") == "asr"
        val key = "$id|$lang|$asr"
        if (key == trackKey) return // 播放器有时会重复拉同一条轨道

        val cues = try {
            CaptionParser.parse(body, asr)
        } catch (e: Exception) {
            DebugLog.log("字幕解析失败：${e.message}")
            return
        }
        if (cues.isEmpty()) {
            DebugLog.log("字幕内容为空（$lang，${body.length} 字节）")
            return
        }
        trackKey = key
        session?.release()
        val cfg = LlmConfig.load(context)
        val translator: Translator = if (cfg.isComplete) LlmTranslator(cues, cfg) else SourceOnlyTranslator(cues.size)
        session = SubtitleSession(cues, translator, LOOKAHEAD)
        val desc = "$lang${if (asr) "·自动" else ""} · ${cues.size} 句"
        setStatus(if (cfg.isComplete) "字幕 $desc · 大模型翻译 ✧" else "字幕 $desc · 还没配置大模型")
        DebugLog.log("YouTube 字幕：$id · $desc")
    }

    private fun onAd(ad: Boolean) {
        if (ad == inAd) return
        inAd = ad
        if (ad) {
            SubtitleHub.clear()
            session?.resetDisplay()
            onStatus?.invoke("广告中，字幕喵先歇会儿 zZ")
        } else {
            onStatus?.invoke(baseStatus)
        }
    }

    private fun setStatus(text: String) {
        baseStatus = text
        if (!inAd) onStatus?.invoke(text)
    }

    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }

    private companion object {
        const val LOOKAHEAD = 5
    }
}

/** 没配置大模型时只显示原文：每条直接视为「已完成、译文为空」。 */
private class SourceOnlyTranslator(size: Int) : Translator {
    override var listener: Translator.Listener? = null
    private val states = List(size) { Translator.State().apply { status = Translator.Status.DONE } }
    override fun state(index: Int) = states[index]
    override fun request(index: Int) = Unit
    override fun shutdown() = Unit
}
