package com.kotori.ytsub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmTuningTest {

    private fun cfg(url: String, model: String) = LlmConfig(url, "", model)

    @Test
    fun thinkingParamsPerProvider() {
        assertEquals("""{"thinking":{"type":"disabled"}}""", ThinkingControl.disableParams(cfg("https://api.deepseek.com", "deepseek-chat")).toString())
        assertEquals("""{"enable_thinking":false}""", ThinkingControl.disableParams(cfg("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus")).toString())
        assertEquals("""{"reasoning_effort":"none"}""", ThinkingControl.disableParams(cfg("https://api.openai.com", "gpt-5.1-mini")).toString())
        assertEquals("""{"reasoning_effort":"minimal"}""", ThinkingControl.disableParams(cfg("https://api.openai.com", "gpt-5-mini")).toString())
        assertEquals("{}", ThinkingControl.disableParams(cfg("https://api.openai.com", "gpt-4o-mini")).toString())
        assertTrue(ThinkingControl.disableParams(cfg("http://10.0.2.2:8000", "x")).has("chat_template_kwargs"))
    }

    @Test
    fun customPromptKeepsFormatAndLang() {
        val c = LlmConfig("u", "", "m", targetLanguage = "日本語", subtitlePrompt = "译成{lang}，语气可爱")
        val sys = Prompts.subtitleSystem(c)
        assertTrue(sys.startsWith("译成日本語，语气可爱"))
        assertTrue(sys.contains("输出要求"))
        assertFalse(sys.contains("{lang}"))
        // 自定义 / 非中文时不带示例
        assertEquals(2, Prompts.subtitleMessages(c, "hi").size)
    }

    @Test
    fun defaultSubtitleHasFewShotAndCurrentMarker() {
        val msgs = Prompts.subtitleMessages(cfg("u", "m"), "hello", before = listOf("a"))
        assertEquals(4, msgs.size)
        assertEquals("【上文】\na\n【当前】\nhello", msgs.last().second)
    }

    @Test
    fun qwen3GetsSoftSwitch() {
        assertTrue(Prompts.pageSystem(cfg("http://x", "Qwen3-8B")).endsWith("/no_think"))
        assertFalse(Prompts.pageSystem(cfg("http://x", "Qwen3-8B").copy(disableThinking = false)).contains("/no_think"))
    }
}
