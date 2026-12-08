package com.kotori.ytsub

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import androidx.webkit.JavaScriptReplyProxy
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 网页翻译（页面那一半在 assets/ytsub_pagetr.js）：
 * - 页面把要翻译的文字块成批发过来（pt_req），这里再按条数 / 字数切成若干批，每批一次大模型请求；
 * - 一批里的每段用 <seg id="n"> 标好，流式输出边收边拆，每段译完立刻回给页面，没译完的也会推半截（pt_partial）；
 * - 译文按原文缓存在进程里，翻回同一页、列表复用时不重复请求。
 * 除了 [onMessage] 的解析，其他都在主线程调用 / 回调。
 */
class PageTranslator(private val context: Context) {

    /** 整页翻译 / 点选模式 / 只看译文；变化时用 [setState] 推给页面。 */
    data class State(val fullPage: Boolean, val pick: Boolean, val onlyTranslation: Boolean)

    var state = State(fullPage = false, pick = false, onlyTranslation = false)
        private set

    private class Item(val pageId: Int, val text: String, val sid: String, val reply: JavaScriptReplyProxy) {
        var retried = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Item>()
    private val executor = Executors.newFixedThreadPool(MAX_CONCURRENT)
    private val calls = Collections.newSetFromMap(ConcurrentHashMap<OpenAiCompatClient.Call, Boolean>())
    private var running = 0
    private var proxy: JavaScriptReplyProxy? = null
    private var sid = ""

    @Volatile
    private var closed = false

    init {
        LlmConfig.load(context).takeIf { it.isComplete }?.let { OpenAiCompatClient(it).warmUp() }
    }

    /** 处理页面消息；不是网页翻译的消息返回 false。 */
    fun onMessage(data: String, reply: JavaScriptReplyProxy): Boolean {
        // 页面发的 JSON 都以 type 打头，网页翻译的 type 以 pt_ 开头；不是的直接交给别人，省一次解析
        if (!data.startsWith("{\"type\":\"pt_")) return false
        val msg = runCatching { JSONObject(data) }.getOrNull() ?: return true
        when (msg.optString("type")) {
            "pt_hello" -> {
                proxy = reply
                sid = msg.optString("sid")
                queue.removeAll { it.sid != sid } // 页面重新加载过，旧页面排着的不用翻了
                pushState()
            }
            "pt_req" -> {
                proxy = reply
                val reqSid = msg.optString("sid")
                val items = msg.optJSONArray("items") ?: return true
                val fresh = ArrayList<Item>()
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i) ?: continue
                    val item = Item(o.optInt("id"), o.optString("text"), reqSid, reply)
                    val hit = CACHE.get(item.text)
                    if (hit != null) send(item, "pt_done", hit) else fresh += item
                }
                if (msg.optBoolean("prio")) fresh.asReversed().forEach { queue.addFirst(it) } else queue.addAll(fresh)
                pump()
            }
        }
        return true
    }

    fun setState(next: State) {
        if (next == state) return
        if (!next.fullPage && state.fullPage) queue.clear() // 关掉整页翻译：排队的不再发（已经在翻的照常回来，进缓存）
        state = next
        pushState()
    }

    fun release() {
        closed = true
        queue.clear()
        calls.forEach { it.cancel() }
        executor.shutdownNow()
    }

    private fun pushState() {
        val p = proxy ?: return
        val json = JSONObject()
            .put("type", "pt_state")
            .put("on", state.fullPage)
            .put("pick", state.pick)
            .put("mode", if (state.onlyTranslation) "only" else "dual")
        runCatching { p.postMessage(json.toString()) }
    }

    private fun send(item: Item, type: String, text: String) {
        val json = JSONObject().put("type", type).put("sid", item.sid).put("id", item.pageId)
        if (type == "pt_error") json.put("msg", text) else json.put("text", text)
        runCatching { item.reply.postMessage(json.toString()) }
    }

    /** 有空闲名额就从队头切一批出去。 */
    private fun pump() {
        while (!closed && running < MAX_CONCURRENT && queue.isNotEmpty()) {
            val batch = takeBatch()
            val cfg = LlmConfig.load(context)
            if (!cfg.isComplete) {
                batch.forEach { send(it, "pt_error", "还没配置大模型") }
                continue
            }
            running++
            executor.execute {
                try {
                    runBatch(cfg, batch)
                } finally {
                    main.post {
                        running--
                        pump()
                    }
                }
            }
        }
    }

    private fun takeBatch(): List<Item> {
        val batch = ArrayList<Item>()
        var chars = 0
        while (queue.isNotEmpty()) {
            val next = queue.first()
            if (batch.isNotEmpty() && (batch.size >= MAX_BATCH_ITEMS || chars + next.text.length > MAX_BATCH_CHARS)) break
            batch += queue.removeFirst()
            chars += next.text.length
        }
        return batch
    }

    /** 在工作线程上跑一批。 */
    private fun runBatch(cfg: LlmConfig, batch: List<Item>) {
        if (closed) return
        val t0 = SystemClock.elapsedRealtime()
        val call = OpenAiCompatClient.Call()
        calls += call
        val parser = SegStreamParser()
        val cleaner = DeltaCleaner()
        val done = HashSet<Int>()
        val raw = StringBuilder()
        var lastPartialAt = 0L

        fun handle(events: List<SegStreamParser.Event>) {
            for (ev in events) {
                val item = batch.getOrNull(ev.id - 1) ?: continue
                if (ev.id in done) continue
                if (ev.complete) {
                    if (ev.text.isEmpty()) continue
                    done += ev.id
                    CACHE.put(item.text, ev.text)
                    main.post { if (!closed) send(item, "pt_done", ev.text) }
                } else {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastPartialAt < PARTIAL_INTERVAL_MS || ev.text.isEmpty()) continue
                    lastPartialAt = now
                    main.post { if (!closed) send(item, "pt_partial", ev.text) }
                }
            }
        }

        try {
            OpenAiCompatClient(cfg).streamChat(call, Prompts.pageMessages(cfg, batch.map { it.text })) { delta ->
                val clean = cleaner.feed(delta)
                raw.append(clean)
                handle(parser.feed(clean))
            }
            if (call.isCancelled) return
            handle(parser.finish())
            // 只有一段、模型又没按格式回（直接给了译文）时，整段输出就是译文
            if (batch.size == 1 && done.isEmpty() && !parser.sawAnyTag) {
                handle(listOf(SegStreamParser.Event(1, raw.toString().trim(), complete = true)))
            }
            val missing = batch.filterIndexed { i, _ -> (i + 1) !in done }
            DebugLog.log("网页翻译 ${batch.size} 段 · ${batch.sumOf { it.text.length }} 字 · ${secs(t0)}" +
                if (missing.isEmpty()) "" else " · 漏了 ${missing.size} 段")
            // 漏掉的单独再翻一次；还漏就报错
            main.post {
                if (closed) return@post
                missing.forEach {
                    if (it.retried) send(it, "pt_error", "模型没有返回这段") else {
                        it.retried = true
                        queue.addFirst(it)
                    }
                }
                pump()
            }
        } catch (e: Exception) {
            if (call.isCancelled || closed) return
            val msg = e.message ?: e.javaClass.simpleName
            DebugLog.log("网页翻译失败（${batch.size} 段）：$msg")
            main.post { batch.filterIndexed { i, _ -> (i + 1) !in done }.forEach { send(it, "pt_error", msg) } }
        } finally {
            calls -= call
        }
    }

    private fun secs(t0: Long) = "%.1fs".format((SystemClock.elapsedRealtime() - t0) / 1000.0)

    companion object {
        private const val MAX_CONCURRENT = 2
        private const val MAX_BATCH_ITEMS = 12
        private const val MAX_BATCH_CHARS = 1800
        private const val PARTIAL_INTERVAL_MS = 120L

        /** 原文 → 译文，整个进程共用（关掉再打开浏览器也还在）。 */
        private val CACHE = LruCache<String, String>(3000)

        /** 改了提示词 / 目标语言后，旧译文不再适用。 */
        fun clearCache() = CACHE.evictAll()
    }
}

/** 网页翻译的设置。整页翻译开关由浏览器里的「译」按钮和首页共用。 */
object PageTrSettings {
    private const val PREFS = "page_translate"
    private const val KEY_FULL_PAGE = "full_page"
    private const val KEY_ONLY = "only_translation"
    private const val KEY_BUTTONS_Y = "buttons_y"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun fullPage(ctx: Context) = prefs(ctx).getBoolean(KEY_FULL_PAGE, false)

    fun setFullPage(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean(KEY_FULL_PAGE, on).apply()

    fun onlyTranslation(ctx: Context) = prefs(ctx).getBoolean(KEY_ONLY, false)

    fun setOnlyTranslation(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean(KEY_ONLY, on).apply()

    /** 悬浮按钮距浏览器顶部的位置（px）；-1 表示没拖过。 */
    fun buttonsY(ctx: Context) = prefs(ctx).getFloat(KEY_BUTTONS_Y, -1f)

    fun setButtonsY(ctx: Context, y: Float) = prefs(ctx).edit().putFloat(KEY_BUTTONS_Y, y).apply()
}

/**
 * 边收边拆 <seg id="n">…</seg>：每次 [feed] 返回新完成的段，以及当前正在输出那段的半截内容。
 * 模型漏写 </seg> 时，下一个 <seg 开头或 [finish] 都算上一段结束。
 */
class SegStreamParser {
    data class Event(val id: Int, val text: String, val complete: Boolean)

    var sawAnyTag = false
        private set

    private val buf = StringBuilder()
    private var pos = 0
    private var current = -1
    private var contentStart = 0

    fun feed(delta: String): List<Event> {
        buf.append(delta)
        val out = ArrayList<Event>()
        while (true) {
            if (current < 0) {
                val m = OPEN.find(buf, pos)
                if (m == null) {
                    pos = maxOf(pos, buf.length - 16) // 末尾可能是半个 <seg …> 标签，留着下次再看
                    break
                }
                sawAnyTag = true
                current = m.groupValues[1].toInt()
                contentStart = m.range.last + 1
                pos = contentStart
                continue
            }
            val close = buf.indexOf(CLOSE, contentStart)
            val nextOpen = OPEN.find(buf, contentStart)?.range?.first ?: -1
            val end = listOf(close, nextOpen).filter { it >= 0 }.minOrNull()
            if (end == null) {
                out += Event(current, partial(buf.substring(contentStart)), complete = false)
                break
            }
            out += Event(current, buf.substring(contentStart, end).trim(), complete = true)
            pos = if (end == close) close + CLOSE.length else end
            current = -1
        }
        return out
    }

    fun finish(): List<Event> {
        if (current < 0) return emptyList()
        val ev = Event(current, partial(buf.substring(contentStart)), complete = true)
        current = -1
        return listOf(ev)
    }

    /** 去掉末尾还没收完的标签（半个 </seg> 或下一段的 <seg）。 */
    private fun partial(s: String): String {
        val lt = s.lastIndexOf('<')
        return (if (lt >= 0 && s.indexOf('>', lt) < 0) s.substring(0, lt) else s).trim()
    }

    private companion object {
        val OPEN = Regex("""<seg\s+id\s*=\s*["']?(\d+)["']?\s*>""")
        const val CLOSE = "</seg>"
    }
}
