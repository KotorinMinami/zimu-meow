package com.kotori.ytsub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SegStreamParserTest {

    /** 依次喂入分片，返回 (完成的段 id → 译文, 出现过的半截内容)。 */
    private fun run(vararg chunks: String): Pair<Map<Int, String>, List<String>> {
        val p = SegStreamParser()
        val done = LinkedHashMap<Int, String>()
        val partials = ArrayList<String>()
        fun take(evs: List<SegStreamParser.Event>) = evs.forEach {
            if (it.complete) done[it.id] = it.text else partials += it.text
        }
        chunks.forEach { take(p.feed(it)) }
        take(p.finish())
        return done to partials
    }

    @Test
    fun splitsSegmentsAcrossChunks() {
        val (done, _) = run("<seg id=\"1\">你", "好</se", "g>\n<seg i", "d=\"2\">世界</seg>")
        assertEquals(mapOf(1 to "你好", 2 to "世界"), done)
    }

    @Test
    fun partialsNeverShowHalfTags() {
        val (_, partials) = run("<seg id=\"1\">第一", "段</s", "eg><seg id=\"2\">第二段<", "/seg>")
        assertTrue(partials.toString(), partials.none { it.contains('<') })
        assertTrue(partials.contains("第一段"))
    }

    @Test
    fun missingCloseTagEndsAtNextSegOrFinish() {
        val (done, _) = run("<seg id=\"1\">甲\n<seg id=\"2\">乙")
        assertEquals(mapOf(1 to "甲", 2 to "乙"), done)
    }

    @Test
    fun keepsInnerNewlinesAndToleratesQuotesAndSpaces() {
        val (done, _) = run("<seg id='3' >第一行\n第二行</seg>", "<seg id=4>x</seg>")
        assertEquals(mapOf(3 to "第一行\n第二行", 4 to "x"), done)
    }

    @Test
    fun ignoresTextOutsideTags() {
        val p = SegStreamParser()
        val evs = p.feed("好的，翻译如下：\n<seg id=\"1\">译文</seg>\n以上。")
        assertEquals(listOf(SegStreamParser.Event(1, "译文", complete = true)), evs)
        assertTrue(p.sawAnyTag)
    }

    @Test
    fun noTagsAtAll() {
        val p = SegStreamParser()
        p.feed("直接给了译文")
        assertTrue(p.finish().isEmpty())
        assertEquals(false, p.sawAnyTag)
    }

    @Test
    fun batchPromptNumbersSegments() {
        val user = Prompts.pageMessages(LlmConfig("u", "", "m"), listOf("Hello", "a </seg> b")).last().second
        assertEquals("<seg id=\"1\">Hello</seg>\n<seg id=\"2\">a  b</seg>", user)
    }
}
