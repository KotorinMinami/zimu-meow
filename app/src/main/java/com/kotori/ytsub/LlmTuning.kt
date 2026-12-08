package com.kotori.ytsub

import org.json.JSONObject
import java.net.URI

/**
 * 关闭「思考」：各家 OpenAI 兼容接口的开关不一样，按域名 / 模型名猜一组参数。
 * 猜错导致 400 时 [OpenAiCompatClient] 会去掉这些参数重试一次，并记住这个接口不再发。
 */
object ThinkingControl {

    fun disableParams(config: LlmConfig): JSONObject {
        val host = runCatching { URI(config.endpoint()).host.orEmpty() }.getOrDefault("").lowercase()
        val port = runCatching { URI(config.endpoint()).port }.getOrDefault(-1)
        val model = config.model.trim().lowercase()
        val o = JSONObject()
        when {
            host.endsWith("openai.com") -> when {
                Regex("""^gpt-5\.\d""").containsMatchIn(model) -> o.put("reasoning_effort", "none")
                model.startsWith("gpt-5") -> o.put("reasoning_effort", "minimal")
                Regex("""^o\d""").containsMatchIn(model) -> o.put("reasoning_effort", "low")
            }
            host.endsWith("anthropic.com") -> Unit // 默认就不思考
            host.contains("generativelanguage.googleapis.com") -> o.put("reasoning_effort", "none")
            host.endsWith("openrouter.ai") -> o.put("reasoning", JSONObject().put("enabled", false))
            host.contains("dashscope") || host.contains("siliconflow") || host.contains("modelscope") ->
                o.put("enable_thinking", false)
            host.endsWith("deepseek.com") || host.contains("bigmodel.cn") || host.endsWith("z.ai") ||
                host.contains("volces.com") || host.contains("moonshot") ->
                o.put("thinking", JSONObject().put("type", "disabled"))
            port == 11434 -> o.put("reasoning_effort", "none").put("think", false) // Ollama
            else -> o // 自建 vLLM / SGLang / LM Studio 等：一般忽略不认识的字段
                .put("enable_thinking", false)
                .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        }
        return o
    }

    /** Qwen3 混合思考模型认提示词里的 /no_think 软开关（不管托管在哪家）。 */
    fun needsSoftSwitch(config: LlmConfig) = config.model.lowercase().contains("qwen3")
}

/** 提示词：用户可以改「角色 / 风格」部分，输出格式要求固定追加在后面，改坏了也不影响解析。 */
object Prompts {

    const val DEFAULT_SUBTITLE = "你是资深的视频字幕译者，负责把 YouTube 视频字幕翻译成{lang}。\n" +
        "- 像字幕组那样翻：口语化、简洁、自然，避免翻译腔，一眼能读完；\n" +
        "- 自动字幕常把一句话切成几段、没有标点、偶尔有识别错误：结合上下文理解意思，但只翻译【当前】这一段，不要把上下文的内容补进来；\n" +
        "- 人名、品牌、频道名用通行译名或保留原文，术语前后一致；\n" +
        "- um、uh、like、you know 之类的口头禅可以省略；[Music]、[Applause] 这类标记译成 [音乐]、[掌声]。"

    const val DEFAULT_PAGE = "你是网页翻译引擎，把网页上的文字（YouTube 的视频标题、简介、评论，Reddit 的帖子、评论等）翻译成{lang}。\n" +
        "- 译文自然通顺，口语、网络用语和梗按意思译，不要翻译腔；\n" +
        "- 人名、频道名、@用户名、#话题、网址、代码、表情符号保持原样；\n" +
        "- 已经是{lang}的内容原样输出。"

    private const val SUBTITLE_FORMAT = "\n\n输出要求：只输出【当前】这一段的{lang}译文本身；" +
        "不要加引号、注释、解释、原文，也不要加「译文：」之类的前缀。"

    private const val PAGE_FORMAT = "\n\n格式要求：输入是若干段 <seg id=\"编号\">原文</seg>，请逐段翻译，" +
        "用同样的格式和编号输出 <seg id=\"编号\">译文</seg>；每段都要输出且只输出一次，按编号顺序；" +
        "保留原有的换行；不要输出 seg 以外的任何内容。"

    fun subtitleSystem(cfg: LlmConfig) = system(cfg, cfg.subtitlePrompt, DEFAULT_SUBTITLE, SUBTITLE_FORMAT)

    fun pageSystem(cfg: LlmConfig) = system(cfg, cfg.pagePrompt, DEFAULT_PAGE, PAGE_FORMAT)

    private fun system(cfg: LlmConfig, custom: String, default: String, format: String): String {
        val lang = cfg.targetLanguage.trim().ifEmpty { LlmConfig.DEFAULT_LANG }
        val s = (custom.trim().ifEmpty { default } + format).replace("{lang}", lang)
        return if (cfg.disableThinking && ThinkingControl.needsSoftSwitch(cfg)) "$s\n/no_think" else s
    }

    /** 字幕请求：system 和示例固定不变（方便服务端前缀缓存），变化的只有最后一条 user。 */
    fun subtitleMessages(
        cfg: LlmConfig,
        source: String,
        before: List<String> = emptyList(),
        after: List<String> = emptyList(),
    ): List<Pair<String, String>> {
        val user = buildString {
            if (before.isNotEmpty()) append("【上文】\n").append(before.joinToString("\n")).append("\n")
            if (after.isNotEmpty()) append("【下文】\n").append(after.joinToString("\n")).append("\n")
            append("【当前】\n").append(source)
        }
        val messages = mutableListOf("system" to subtitleSystem(cfg))
        if (cfg.subtitlePrompt.isBlank() && isChinese(cfg)) {
            // 一组小示例：教模型「切碎的半句也只译这半句、不加多余内容」
            messages += "user" to "【上文】\nso I was walking down the street\n【下文】\nand he just looked at me like\n【当前】\nwhen this guy comes up to me"
            messages += "assistant" to "这时有个人朝我走过来"
        }
        messages += "user" to user
        return messages
    }

    fun pageMessages(cfg: LlmConfig, texts: List<String>): List<Pair<String, String>> {
        val user = texts.withIndex().joinToString("\n") { (i, t) ->
            "<seg id=\"${i + 1}\">${t.replace("</seg>", "")}</seg>"
        }
        return listOf("system" to pageSystem(cfg), "user" to user)
    }

    private fun isChinese(cfg: LlmConfig) = cfg.targetLanguage.trim().ifEmpty { LlmConfig.DEFAULT_LANG }.contains("中文")
}
