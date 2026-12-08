package com.kotori.ytsub

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 用 OpenAI 兼容接口逐条翻译字幕：
 * - 每条单独请求，附带前两句、后一句作为语境，输出就是译文本身，不需要解析；
 * - 限制并发，配合 [SubtitleSession] 的预翻译窗口，播放到时通常已经译好，来不及的流式显示；
 * - 出错（网络 / 429 / 5xx）且还没输出时重试一次。
 */
class LlmTranslator(
    private val cues: List<Cue>,
    private val config: LlmConfig,
    maxConcurrent: Int = 4,
) : Translator {

    override var listener: Translator.Listener? = null

    private val client = OpenAiCompatClient(config)
    private val states = List(cues.size) { Translator.State() }
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(maxConcurrent)
    private val calls = Collections.newSetFromMap(ConcurrentHashMap<OpenAiCompatClient.Call, Boolean>())

    @Volatile
    private var closed = false

    init {
        client.warmUp() // 第一句之前先把连接建好
    }

    override fun state(index: Int) = states[index]

    override fun request(index: Int) {
        val st = states[index]
        if (closed || st.status != Translator.Status.PENDING) return
        st.status = Translator.Status.RUNNING
        val messages = Prompts.subtitleMessages(
            config,
            source = cues[index].source,
            before = cues.subList(maxOf(0, index - 2), index).map { it.source },
            after = listOfNotNull(cues.getOrNull(index + 1)?.source),
        )
        executor.execute { run(index, messages) }
    }

    override fun shutdown() {
        closed = true
        calls.forEach { it.cancel() }
        executor.shutdownNow()
    }

    private fun run(index: Int, messages: List<Pair<String, String>>) {
        val t0 = SystemClock.elapsedRealtime()
        var attempt = 0
        while (!closed) {
            val call = OpenAiCompatClient.Call()
            calls += call
            val cleaner = DeltaCleaner()
            var firstAt = 0L
            try {
                client.streamChat(call, messages) { raw ->
                    val delta = cleaner.feed(raw)
                    if (delta.isNotEmpty()) {
                        if (firstAt == 0L) firstAt = SystemClock.elapsedRealtime()
                        onMain {
                            states[index].text.append(delta)
                            listener?.onDelta(index, delta)
                        }
                    }
                }
                if (call.isCancelled) return
                onMain {
                    states[index].status = Translator.Status.DONE
                    listener?.onDone(index)
                }
                DebugLog.log("#${index + 1} 首字 ${secs(firstAt, t0)} · 完成 ${secs(SystemClock.elapsedRealtime(), t0)}")
                return
            } catch (e: Exception) {
                if (call.isCancelled || closed) return
                val api = e as? OpenAiCompatClient.ApiException
                val retryable = firstAt == 0L && attempt == 0 &&
                    (api == null || api.httpCode == 429 || api.httpCode >= 500)
                if (!retryable) {
                    val msg = e.message ?: e.javaClass.simpleName
                    onMain {
                        states[index].status = Translator.Status.ERROR
                        states[index].error = msg
                        listener?.onError(index, msg)
                    }
                    DebugLog.log("#${index + 1} 翻译失败：$msg")
                    return
                }
                attempt++
                DebugLog.log("#${index + 1} 出错，重试一次：${e.message}")
            } finally {
                calls -= call
            }
            try {
                Thread.sleep(800)
            } catch (ie: InterruptedException) {
                return
            }
        }
    }

    private inline fun onMain(crossinline block: () -> Unit) {
        main.post { if (!closed) block() }
    }
}

/**
 * 清理流式输出：
 * - 去掉推理模型开头的 <think>…</think>（标签可能被拆在多个分片里）；
 * - 去掉开头空白；中间的空白先暂存，后面确实还有内容时才输出，所以结尾空白不会出现。
 */
internal class DeltaCleaner {
    private val buffer = StringBuilder()
    private var headResolved = false
    private var inThink = false
    private val pendingSpace = StringBuilder()
    private var emittedAny = false

    fun feed(raw: String): String {
        var s = raw
        if (!headResolved) {
            buffer.append(s)
            val head = buffer.toString().trimStart()
            if (head.isEmpty()) return ""
            if (head.length < THINK_OPEN.length && THINK_OPEN.startsWith(head)) return "" // 可能是 <think> 的前半截
            headResolved = true
            buffer.clear()
            if (head.startsWith(THINK_OPEN)) {
                inThink = true
                s = head.substring(THINK_OPEN.length)
            } else {
                s = head
            }
        }
        if (inThink) {
            buffer.append(s)
            val end = buffer.indexOf(THINK_CLOSE)
            if (end < 0) {
                // 只保留尾部几个字符，用来识别被拆开的 </think>
                if (buffer.length > THINK_CLOSE.length) buffer.delete(0, buffer.length - THINK_CLOSE.length)
                return ""
            }
            s = buffer.substring(end + THINK_CLOSE.length)
            buffer.clear()
            inThink = false
        }
        val out = StringBuilder()
        for (ch in s) {
            if (ch.isWhitespace()) {
                if (emittedAny) pendingSpace.append(ch)
            } else {
                out.append(pendingSpace).append(ch)
                pendingSpace.clear()
                emittedAny = true
            }
        }
        return out.toString()
    }

    private companion object {
        const val THINK_OPEN = "<think>"
        const val THINK_CLOSE = "</think>"
    }
}
