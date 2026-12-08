package com.kotori.ytsub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** OpenAI 兼容接口配置（DeepSeek、通义、Moonshot、OpenRouter、Ollama、LM Studio 等都适用）。 */
data class LlmConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    /** 尽量关闭推理模型的「思考」，首字快很多。 */
    val disableThinking: Boolean = true,
    val targetLanguage: String = DEFAULT_LANG,
    /** 自定义提示词（角色 / 风格部分），留空用默认；{lang} 会替换成目标语言。 */
    val subtitlePrompt: String = "",
    val pagePrompt: String = "",
    /** 额外合并进请求体的 JSON，比如 {"temperature":0.3}；优先级最高。 */
    val extraBody: String = "",
) {

    val isComplete: Boolean get() = baseUrl.isNotBlank() && model.isNotBlank()

    /** 补全为 …/chat/completions；只填了域名时补上 /v1。 */
    fun endpoint(): String {
        var url = baseUrl.trim().trimEnd('/')
        if (url.endsWith("/chat/completions")) return url
        val path = runCatching { URI(url).path.orEmpty() }.getOrDefault("")
        if (path.isEmpty() || path == "/") url += "/v1"
        return "$url/chat/completions"
    }

    companion object {
        private const val PREFS = "llm_config"
        const val DEFAULT_LANG = "简体中文"

        fun load(ctx: Context): LlmConfig {
            val p = prefs(ctx)
            return LlmConfig(
                p.getString("base_url", "").orEmpty(),
                p.getString("api_key", "").orEmpty(),
                p.getString("model", "").orEmpty(),
                p.getBoolean("disable_thinking", true),
                p.getString("target_lang", DEFAULT_LANG).orEmpty().ifBlank { DEFAULT_LANG },
                p.getString("subtitle_prompt", "").orEmpty(),
                p.getString("page_prompt", "").orEmpty(),
                p.getString("extra_body", "").orEmpty(),
            )
        }

        fun save(ctx: Context, cfg: LlmConfig) = prefs(ctx).edit()
            .putString("base_url", cfg.baseUrl.trim())
            .putString("api_key", cfg.apiKey.trim())
            .putString("model", cfg.model.trim())
            .putBoolean("disable_thinking", cfg.disableThinking)
            .putString("target_lang", cfg.targetLanguage.trim().ifEmpty { DEFAULT_LANG })
            .putString("subtitle_prompt", cfg.subtitlePrompt.trim())
            .putString("page_prompt", cfg.pagePrompt.trim())
            .putString("extra_body", cfg.extraBody.trim())
            .apply()

        private fun prefs(ctx: Context) =
            ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
}

/**
 * 极简 OpenAI 兼容 Chat Completions 流式客户端（SSE），无第三方依赖。
 * [streamChat] 是阻塞调用，请在工作线程执行。
 *
 * 提速：正常结束时把响应读完再 close（不 disconnect），连接回到系统连接池，
 * 下一句直接复用 TCP/TLS；[warmUp] 在开始翻译前先把连接建好。
 */
class OpenAiCompatClient(private val config: LlmConfig) {

    class ApiException(val httpCode: Int, message: String) : IOException(message)

    /** 一次请求的句柄，可从任意线程取消（会直接断开连接）。 */
    class Call {
        @Volatile
        var isCancelled = false
            private set

        @Volatile
        internal var connection: HttpURLConnection? = null

        fun cancel() {
            isCancelled = true
            connection?.disconnect()
        }
    }

    /** 发送 (role, content) 消息列表，每收到一段增量就回调 [onDelta]（在调用线程上）。 */
    fun streamChat(call: Call, messages: List<Pair<String, String>>, onDelta: (String) -> Unit) {
        val key = "${config.endpoint()}|${config.model.trim()}"
        val auto = if (config.disableThinking && key !in NO_AUTO_PARAMS) ThinkingControl.disableParams(config) else JSONObject()
        try {
            streamOnce(call, messages, auto, onDelta)
        } catch (e: ApiException) {
            // 关思考的参数这家不认（400/422）：去掉重试一次，并记住
            if (auto.length() == 0 || call.isCancelled || (e.httpCode != 400 && e.httpCode != 422)) throw e
            NO_AUTO_PARAMS += key
            DebugLog.log("接口不认关思考参数 ${auto.keys().asSequence().toList()}，已去掉重试")
            streamOnce(call, messages, JSONObject(), onDelta)
        }
    }

    /** 提前和服务器建好 TCP/TLS 连接放进连接池（发个空 GET，结果不管）。 */
    fun warmUp() {
        thread(name = "llm-warmup", isDaemon = true) {
            runCatching {
                val conn = URL(config.endpoint()).openConnection() as HttpURLConnection
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                val code = conn.responseCode
                (if (code >= 400) conn.errorStream else conn.inputStream)?.use { it.readBytes() }
            }
        }
    }

    private fun streamOnce(call: Call, messages: List<Pair<String, String>>, auto: JSONObject, onDelta: (String) -> Unit) {
        val conn = URL(config.endpoint()).openConnection() as HttpURLConnection
        call.connection = conn
        if (call.isCancelled) return
        var reusable = false
        var sawReasoning = false
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept", "text/event-stream")
            if (config.apiKey.isNotBlank()) {
                conn.setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            }
            val body = JSONObject()
                .put("model", config.model.trim())
                .put("stream", true)
                .put("messages", JSONArray().apply {
                    messages.forEach { (role, content) -> put(JSONObject().put("role", role).put("content", content)) }
                })
            merge(body, auto)
            if (config.extraBody.isNotBlank()) {
                runCatching { JSONObject(config.extraBody) }
                    .onSuccess { merge(body, it) }
                    .onFailure { DebugLog.log("额外请求参数不是合法 JSON，已忽略") }
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                reusable = true
                throw ApiException(code, "HTTP $code ${errorMessage(err)}".trim())
            }
            val contentType = conn.contentType.orEmpty()
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                if (contentType.contains("application/json")) {
                    // 个别服务会忽略 stream=true，直接返回完整 JSON
                    val content = JSONObject(reader.readText()).optJSONArray("choices")
                        ?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                    if (content.isNotEmpty()) onDelta(content)
                    reusable = true
                    return
                }
                var finished = false
                while (!call.isCancelled) {
                    val line = reader.readLine()
                    if (line == null) {
                        finished = true
                        break
                    }
                    if (!line.startsWith("data:")) continue
                    val data = line.substring(5).trim()
                    if (data == "[DONE]") {
                        // 把剩下的读完，连接才能回到连接池复用
                        var guard = 0
                        while (guard++ < 64 && reader.readLine() != null) Unit
                        finished = true
                        break
                    }
                    if (data.isEmpty()) continue
                    val json = try {
                        JSONObject(data)
                    } catch (e: Exception) {
                        continue
                    }
                    json.optJSONObject("error")?.let { throw ApiException(code, it.optString("message", data)) }
                    val delta = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: continue
                    if (!sawReasoning && (delta.optString("reasoning_content").isNotEmpty() || delta.optString("reasoning").isNotEmpty())) {
                        sawReasoning = true
                        DebugLog.log("⚠ 模型还在「思考」（${config.model}），会慢一些；可换非推理模型或在额外参数里关掉")
                    }
                    if (delta.isNull("content")) continue
                    val content = delta.optString("content")
                    if (content.isNotEmpty()) onDelta(content)
                }
                reusable = finished && !call.isCancelled
            }
        } finally {
            if (!reusable) conn.disconnect() // 取消 / 出错才断开；正常结束的连接留给下一次复用
            call.connection = null
        }
    }

    private fun merge(into: JSONObject, from: JSONObject) {
        for (k in from.keys()) into.put(k, from.get(k))
    }

    private fun errorMessage(body: String): String {
        val msg = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
        return (msg ?: body).replace('\n', ' ').take(200)
    }

    private companion object {
        /** 不认关思考参数的「接口|模型」，进程内记住，不再每次都先失败一次。 */
        val NO_AUTO_PARAMS: MutableSet<String> = ConcurrentHashMap.newKeySet()
    }
}
