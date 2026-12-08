package com.kotori.ytsub

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.random.Random

/**
 * 字幕翻译器：按字幕条目的下标翻译。
 * [request]/[state] 只在主线程调用，[Listener] 回调也都在主线程。
 */
interface Translator {

    enum class Status { PENDING, RUNNING, DONE, ERROR }

    class State {
        val text = StringBuilder()
        var status = Status.PENDING
        var error: String? = null
    }

    interface Listener {
        fun onDelta(index: Int, delta: String)
        fun onDone(index: Int)
        fun onError(index: Int, message: String)
    }

    var listener: Listener?

    fun state(index: Int): State

    /** 确保第 [index] 条已开始翻译；已经开始或完成的不会重复请求。 */
    fun request(index: Int)

    /** 停止所有进行中的翻译，之后不再回调。 */
    fun shutdown()
}

/** 把预置译文按「首 token 延迟 + 逐 token 输出」模拟出来，不联网。 */
class SimulatedTranslator(private val cues: List<Cue>) : Translator {

    override var listener: Translator.Listener? = null

    private val states = List(cues.size) { Translator.State() }
    private val handler = Handler(Looper.getMainLooper())
    private val token = Any()

    override fun state(index: Int) = states[index]

    override fun request(index: Int) {
        val st = states[index]
        if (st.status != Translator.Status.PENDING) return
        st.status = Translator.Status.RUNNING
        var t = SystemClock.uptimeMillis() + Random.nextLong(200, 500) // 模拟首 token 延迟
        for (piece in tokenize(cues[index].translation.orEmpty())) {
            handler.postAtTime({
                st.text.append(piece)
                listener?.onDelta(index, piece)
            }, token, t)
            t += Random.nextLong(40, 120)
        }
        handler.postAtTime({
            st.status = Translator.Status.DONE
            listener?.onDone(index)
        }, token, t)
    }

    override fun shutdown() = handler.removeCallbacksAndMessages(token)

    /** 中文大模型输出大约 1~2 个字一个 token，这里随机 1~3 个字符一段。 */
    private fun tokenize(text: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            val n = minOf(Random.nextInt(1, 4), text.codePointCount(i, text.length))
            val end = text.offsetByCodePoints(i, n)
            out += text.substring(i, end)
            i = end
        }
        return out
    }
}
