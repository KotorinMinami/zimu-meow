package com.kotori.ytsub

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import kotlin.math.min
import kotlin.math.roundToInt

/** 页面底色 + 交错排列的小圆点，偶尔夹一颗小爱心。 */
class PolkaDotDrawable(baseColor: Int, dotColor: Int, heartColor: Int, density: Float) : Drawable() {
    private val spacing = 26 * density
    private val radius = 2.2f * density
    private val base = Paint().apply { color = baseColor }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dotColor }
    private val heart = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = heartColor }

    /** 以原点为中心、约 8dp 宽的爱心。 */
    private val heartPath = Path().apply {
        val s = density
        moveTo(0f, 3.4f * s)
        cubicTo(-5.2f * s, -0.2f * s, -4.4f * s, -4.2f * s, -2f * s, -4f * s)
        cubicTo(-1f * s, -3.9f * s, -0.3f * s, -3.2f * s, 0f, -2.4f * s)
        cubicTo(0.3f * s, -3.2f * s, 1f * s, -3.9f * s, 2f * s, -4f * s)
        cubicTo(4.4f * s, -4.2f * s, 5.2f * s, -0.2f * s, 0f, 3.4f * s)
        close()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.drawRect(b, base)
        var row = 0
        var y = b.top + spacing / 2
        while (y - radius < b.bottom) {
            var col = 0
            var x = b.left + if (row % 2 == 0) spacing / 2 else spacing
            while (x - radius < b.right) {
                if ((row * 7 + col * 3) % 11 == 0) {
                    canvas.save()
                    canvas.translate(x, y)
                    canvas.drawPath(heartPath, heart)
                    canvas.restore()
                } else {
                    canvas.drawCircle(x, y, radius, dot)
                }
                x += spacing
                col++
            }
            y += spacing * 0.866f
            row++
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/**
 * 字幕条背景：半透明深紫圆角条 + 樱花粉细描边；[ears] 打开时顶上多一对小猫耳，
 * 占用顶部 [earHeight] 像素，使用方要把这段加进顶部内边距。
 */
class CatBubbleDrawable(density: Float) : Drawable() {
    var ears = true
        set(value) {
            if (field == value) return
            field = value
            rebuild()
            invalidateSelf()
        }

    val earHeight = (9 * density).roundToInt()

    private val d = density
    private val radius = 16 * density
    private val earWidth = 20 * density
    private val earInset = 22 * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xD92A2134.toInt() }
    private val innerEar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFF8DB5.toInt() }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        strokeJoin = Paint.Join.ROUND
        color = 0xB3FF9EC0.toInt()
    }
    private val outline = Path()
    private val inner = Path()

    override fun onBoundsChange(bounds: Rect) = rebuild()

    private fun rebuild() {
        outline.reset()
        inner.reset()
        val b = bounds
        if (b.isEmpty) return
        val half = stroke.strokeWidth / 2
        val l = b.left + half
        val r = b.right - half
        val t = b.top + half
        val bottom = b.bottom - half
        val top = if (ears) b.top + earHeight.toFloat() else t
        val rr = min(radius, (bottom - top) / 2)
        outline.addRoundRect(l, top, r, bottom, rr, rr, Path.Direction.CW)
        if (!ears || r - l < 2 * (earInset + earWidth)) return
        addEar(l + earInset, top, t, tipAt = 0.35f)
        addEar(r - earInset - earWidth, top, t, tipAt = 0.65f)
    }

    /** 底边在 [base]、耳尖在 [tip] 的一只耳朵；[tipAt] 是耳尖在耳宽上的位置（略偏外侧更像猫）。 */
    private fun addEar(x: Float, base: Float, tip: Float, tipAt: Float) {
        val tipX = x + earWidth * tipAt
        val ear = Path().apply {
            moveTo(x, base + 4 * d)
            lineTo(tipX - 2 * d, tip + 2.5f * d)
            quadTo(tipX, tip - 1.5f * d, tipX + 2 * d, tip + 2.5f * d)
            lineTo(x + earWidth, base + 4 * d)
            close()
        }
        outline.op(ear, Path.Op.UNION) // 合成一个轮廓，描边不会穿过耳根，半透明也不会叠色
        inner.moveTo(x + earWidth * 0.28f, base + 0.5f * d)
        inner.lineTo(tipX, tip + 4.5f * d)
        inner.lineTo(x + earWidth * 0.72f, base + 0.5f * d)
        inner.close()
    }

    override fun draw(canvas: Canvas) {
        canvas.drawPath(outline, fill)
        if (ears) canvas.drawPath(inner, innerEar)
        canvas.drawPath(outline, stroke)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
