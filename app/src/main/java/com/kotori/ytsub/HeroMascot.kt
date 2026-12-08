package com.kotori.ytsub

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.TextView
import kotlin.random.Random

/**
 * 首页头图里的字幕喵：轻轻上下浮动、隔一会儿眨眼，悬浮层没就绪时换成委屈脸；
 * 戳一下会弹一下、冒个小爱心，气泡里说句俏皮话，过一会儿再回到状态提示。
 */
class HeroMascot(
    private val face: ImageView,
    private val bubble: TextView,
    private val pop: TextView,
    private val sparkles: List<View>,
) {
    private val density = face.resources.displayMetrics.density
    private var sad = false
    private var message: CharSequence = ""
    private var reacting = false
    private var lastPhrase = -1
    private val loops = mutableListOf<Animator>()

    private val blink = object : Runnable {
        override fun run() {
            if (!sad && !reacting) {
                face.setImageResource(R.drawable.ic_mascot_blink)
                face.postDelayed(unblink, BLINK_MS)
            }
            face.postDelayed(this, nextBlinkDelay())
        }
    }
    private val unblink = Runnable { if (!reacting) face.setImageResource(restFace()) }
    private val calmDown = Runnable {
        reacting = false
        showRest()
    }

    init {
        face.setOnClickListener { poke() }
    }

    fun start() {
        loops += ObjectAnimator.ofFloat(face, View.TRANSLATION_Y, 0f, -5 * density).apply {
            duration = 1600
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        sparkles.forEachIndexed { i, v ->
            loops += ObjectAnimator.ofPropertyValuesHolder(
                v,
                PropertyValuesHolder.ofFloat(View.ALPHA, 0.2f, 1f),
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.6f, 1.1f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.6f, 1.1f),
            ).apply {
                duration = 1100L + 380L * i
                startDelay = 300L * i
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
            }
        }
        loops.forEach { it.start() }
        face.postDelayed(blink, nextBlinkDelay())
    }

    fun stop() {
        loops.forEach { it.cancel() }
        loops.clear()
        face.removeCallbacks(blink)
        face.removeCallbacks(unblink)
        face.removeCallbacks(calmDown)
        reacting = false
        showRest()
    }

    /** 状态变化时调用：[sad] 表示悬浮层没就绪，[message] 显示在气泡里。 */
    fun show(sad: Boolean, message: CharSequence) {
        this.sad = sad
        this.message = message
        if (!reacting) showRest()
    }

    private fun showRest() {
        face.setImageResource(restFace())
        say(message)
    }

    private fun restFace() = if (sad) R.drawable.ic_mascot_sad else R.drawable.ic_mascot

    /** 换气泡文字；内容变了就从尖角处轻轻弹一下。 */
    private fun say(text: CharSequence) {
        if (bubble.text.toString() == text.toString()) return
        bubble.text = text
        bubble.pivotX = 46 * density
        bubble.pivotY = 0f
        bubble.scaleX = 0.94f
        bubble.scaleY = 0.94f
        bubble.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(OvershootInterpolator(2.5f)).start()
    }

    private fun poke() {
        reacting = true
        face.removeCallbacks(unblink)
        face.removeCallbacks(calmDown)
        say(nextPhrase())
        if (sad) {
            // 委屈地摇摇头
            ObjectAnimator.ofFloat(face, View.ROTATION, 0f, -9f, 8f, -6f, 4f, 0f).setDuration(480).start()
        } else {
            face.setImageResource(R.drawable.ic_mascot_excited)
            // 以脚底为支点压扁再回弹
            face.pivotX = face.width / 2f
            face.pivotY = face.height.toFloat()
            face.animate().cancel()
            face.animate().scaleX(1.12f).scaleY(0.88f).setDuration(90).setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    face.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(OvershootInterpolator(3f)).start()
                }
                .start()
            popHeart()
        }
        face.postDelayed(calmDown, REACT_MS)
    }

    private fun popHeart() {
        pop.animate().cancel()
        pop.text = POPS[Random.nextInt(POPS.size)]
        pop.visibility = View.VISIBLE
        pop.alpha = 1f
        pop.translationY = 0f
        pop.scaleX = 0.5f
        pop.scaleY = 0.5f
        pop.animate().translationY(-22 * density).alpha(0f).scaleX(1.3f).scaleY(1.3f)
            .setDuration(900).setInterpolator(DecelerateInterpolator())
            .withEndAction { pop.visibility = View.INVISIBLE }
            .start()
    }

    private fun nextPhrase(): String {
        val list = if (sad) SAD_PHRASES else HAPPY_PHRASES
        var i = Random.nextInt(list.size)
        if (i == lastPhrase) i = (i + 1) % list.size
        lastPhrase = i
        return list[i]
    }

    private companion object {
        const val BLINK_MS = 140L
        const val REACT_MS = 2600L
        val POPS = listOf("♡", "♪", "✧")
        val HAPPY_PHRASES = listOf(
            "摸摸头～ 好舒服 (=^･ω･^=)",
            "字幕喵随时待命！🐾",
            "今天也一起看视频学英语吧 ✧",
            "再戳要害羞了啦 (〃▽〃)",
            "喵呜～ 想看什么视频呀？",
            "翻译交给我，你只管看就好 ♪",
        )
        val SAD_PHRASES = listOf(
            "呜…先帮我打开无障碍嘛 (つд⊂)",
            "悬浮层没开，字幕喵出不去啦 (；へ；)",
        )

        fun nextBlinkDelay() = 2200L + Random.nextLong(2800)
    }
}
