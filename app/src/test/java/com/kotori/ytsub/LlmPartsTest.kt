package com.kotori.ytsub

import org.junit.Assert.assertEquals
import org.junit.Test

class LlmPartsTest {

    private fun clean(vararg chunks: String): String {
        val cleaner = DeltaCleaner()
        return chunks.joinToString("") { cleaner.feed(it) }
    }

    @Test
    fun stripsLeadingAndTrailingWhitespace() = assertEquals("你好，世界", clean("\n\n 你好", "，世界", "\n"))

    @Test
    fun keepsInnerWhitespace() = assertEquals("第一行\n第二行", clean("第一行", "\n", "第二行", "  \n"))

    @Test
    fun dropsThinkBlockSplitAcrossChunks() =
        assertEquals("译文", clean("<thi", "nk>\n嗯，用户要", "我翻译</th", "ink>\n\n译", "文"))

    @Test
    fun dropsThinkBlockInSingleChunk() = assertEquals("好的", clean("<think>想一想</think>\n好的"))

    @Test
    fun passesTextStartingWithAngleBracket() = assertEquals("<b>粗体", clean("<b>", "粗体"))

    @Test
    fun endpointNormalization() {
        fun ep(url: String) = LlmConfig(url, "", "m").endpoint()
        assertEquals("https://api.deepseek.com/v1/chat/completions", ep("https://api.deepseek.com"))
        assertEquals("https://api.openai.com/v1/chat/completions", ep("https://api.openai.com/v1/"))
        assertEquals(
            "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
            ep(" https://dashscope.aliyuncs.com/compatible-mode/v1 "),
        )
        assertEquals("http://10.0.2.2:11434/v1/chat/completions", ep("http://10.0.2.2:11434/v1/chat/completions"))
    }
}
