package com.kotori.ytsub

import org.json.JSONObject
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 把 YouTube timedtext 响应解析成字幕条目。支持 json3（网页播放器默认）、srv3、旧版 XML。
 *
 * - 人工字幕：每个事件就是一行，直接用；
 * - 自动生成字幕（asr）：是逐词碎片、滚动显示的，先拿到每个词的时间，
 *   再按停顿 / 句末标点 / 长度切成句子，翻译效果和阅读体验都好很多。
 */
object CaptionParser {

    fun parse(body: String, asr: Boolean): List<Cue> {
        val text = body.trimStart()
        return when {
            text.startsWith("{") -> parseJson3(text, asr)
            text.startsWith("<") -> parseXml(text, asr)
            else -> emptyList()
        }
    }

    private class Word(val t: Long, val text: String)

    private fun parseJson3(body: String, asr: Boolean): List<Cue> {
        val events = JSONObject(body).optJSONArray("events") ?: return emptyList()
        val lines = ArrayList<Cue>()
        val words = ArrayList<Word>()
        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            val segs = ev.optJSONArray("segs") ?: continue
            val start = ev.optLong("tStartMs")
            val dur = ev.optLong("dDurationMs")
            if (asr) {
                for (j in 0 until segs.length()) {
                    val seg = segs.optJSONObject(j) ?: continue
                    val w = seg.optString("utf8").trim()
                    if (w.isNotEmpty()) words += Word(start + seg.optLong("tOffsetMs"), w)
                }
            } else {
                val line = buildString {
                    for (j in 0 until segs.length()) append(segs.optJSONObject(j)?.optString("utf8").orEmpty())
                }.clean()
                if (line.isNotEmpty() && dur > 0) lines += Cue(start, start + dur, line)
            }
        }
        return if (asr) groupWords(words) else normalize(lines)
    }

    private fun parseXml(body: String, asr: Boolean): List<Cue> {
        val factory = DocumentBuilderFactory.newInstance()
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        factory.isExpandEntityReferences = false
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(body)))

        val ps = doc.getElementsByTagName("p") // srv3：t / d 单位毫秒
        if (ps.length > 0) {
            val lines = ArrayList<Cue>()
            val words = ArrayList<Word>()
            for (i in 0 until ps.length) {
                val p = ps.item(i) as Element
                val start = p.getAttribute("t").toLongOrNull() ?: continue
                val dur = p.getAttribute("d").toLongOrNull() ?: 0L
                val spans = p.getElementsByTagName("s")
                if (asr && spans.length > 0) {
                    for (j in 0 until spans.length) {
                        val s = spans.item(j) as Element
                        val w = s.textContent.trim()
                        if (w.isNotEmpty()) words += Word(start + (s.getAttribute("t").toLongOrNull() ?: 0L), w)
                    }
                } else {
                    val line = p.textContent.clean()
                    if (line.isNotEmpty() && dur > 0) lines += Cue(start, start + dur, line)
                }
            }
            return if (asr && words.isNotEmpty()) groupWords(words) else normalize(lines)
        }

        val texts = doc.getElementsByTagName("text") // 旧版：start / dur 单位秒
        val lines = ArrayList<Cue>()
        for (i in 0 until texts.length) {
            val el = texts.item(i) as Element
            val start = el.getAttribute("start").toDoubleOrNull() ?: continue
            val dur = el.getAttribute("dur").toDoubleOrNull() ?: continue
            val line = decodeEntities(el.textContent).clean()
            if (line.isNotEmpty()) lines += Cue((start * 1000).toLong(), ((start + dur) * 1000).toLong(), line)
        }
        return normalize(lines)
    }

    /** 自动字幕：按停顿 > 1.2s、句末标点、14 个词或 6.5 秒切句。 */
    private fun groupWords(input: List<Word>): List<Cue> {
        if (input.isEmpty()) return emptyList()
        val words = input.sortedBy { it.t }
        val cues = ArrayList<Cue>()
        var group = ArrayList<Word>()

        fun flush(nextT: Long?) {
            if (group.isEmpty()) return
            val lastT = group.last().t
            val end = if (nextT != null && nextT - lastT < 1500) nextT else lastT + 900
            val text = StringBuilder()
            for (w in group) {
                if (text.isNotEmpty() && needsSpace(text.last(), w.text.first())) text.append(' ')
                text.append(w.text)
            }
            cues += Cue(group.first().t, end, text.toString().clean())
            group = ArrayList()
        }

        for (w in words) {
            if (group.isNotEmpty()) {
                val prev = group.last()
                val gap = w.t - prev.t
                val span = w.t - group.first().t
                val sentenceEnd = prev.text.last() in SENTENCE_END && group.size >= 3
                if (gap > 1200 || sentenceEnd || group.size >= 14 || span > 6500) flush(w.t)
            }
            group += w
        }
        flush(null)
        return cues
    }

    /** 排序、去重，并保证条目之间不重叠（字幕会话要求按时间互不重叠）。 */
    private fun normalize(lines: List<Cue>): List<Cue> {
        val sorted = lines.sortedBy { it.startMs }
        val out = ArrayList<Cue>(sorted.size)
        for (cue in sorted) {
            val prev = out.lastOrNull()
            if (prev != null && prev.startMs == cue.startMs) {
                if (cue.source != prev.source) out[out.lastIndex] = prev.copy(source = prev.source + " " + cue.source)
                continue
            }
            if (prev != null && prev.endMs > cue.startMs) out[out.lastIndex] = prev.copy(endMs = cue.startMs)
            out += cue
        }
        return out
    }

    private fun needsSpace(a: Char, b: Char) = !isCjk(a) && !isCjk(b)

    private fun isCjk(c: Char) = c.code >= 0x2E80

    private fun String.clean() = replace('\n', ' ').replace(Regex("\\s+"), " ").trim()

    private fun decodeEntities(s: String) = s.replace("&#39;", "'").replace("&quot;", "\"")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    private val SENTENCE_END = setOf('.', '?', '!', '。', '？', '！')
}
