package io.github.abdullahkaraman.pano

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Mac ile telefon arasındaki bağlantı. Kapalıyken çizgi kopuk, beklerken kesik çizgi akar,
 * bağlıyken düz çizginin üstünde sarı not durur. Hareket sistem animasyon ölçeğine uyar.
 */
class BridgeView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    enum class State { OFF, WAITING, CONNECTED }

    var state = State.OFF
        set(value) {
            if (field == value) return
            field = value
            syncAnimation()
            invalidate()
        }

    private val dp = resources.displayMetrics.density
    private val ink = context.getColor(R.color.ink)
    private val lead = context.getColor(R.color.lead)
    private val rule = context.getColor(R.color.rule)
    private val note = context.getColor(R.color.note)
    private val noteInk = context.getColor(R.color.icon_bg) // sarı kâğıt her temada koyu yazı taşır

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * dp
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private val path = Path()

    private val dashOn = 6 * dp
    private val dashOff = 7 * dp
    private var phase = 0f
    private val flow = ValueAnimator.ofFloat(0f, dashOn + dashOff).apply {
        duration = 900
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnimation()
    }

    override fun onDetachedFromWindow() {
        flow.cancel()
        super.onDetachedFromWindow()
    }

    private fun syncAnimation() {
        if (state == State.WAITING && isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()) {
            if (!flow.isStarted) flow.start()
        } else {
            flow.cancel()
            phase = 0f
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (88 * dp).toInt()
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val deviceColor = if (state == State.OFF) lead else ink

        // Mac: ekran + taban.
        val macW = 72 * dp
        val macH = 46 * dp
        val macLeft = 7 * dp
        stroke.color = deviceColor
        rect.set(macLeft, cy - macH / 2 - 6 * dp, macLeft + macW, cy + macH / 2 - 6 * dp)
        canvas.drawRoundRect(rect, 6 * dp, 6 * dp, stroke)
        canvas.drawLine(macLeft - 6 * dp, rect.bottom + 5 * dp, macLeft + macW + 6 * dp, rect.bottom + 5 * dp, stroke)

        // Telefon.
        val phoneW = 34 * dp
        val phoneH = 62 * dp
        val phoneRight = width - 2 * dp
        rect.set(phoneRight - phoneW, cy - phoneH / 2, phoneRight, cy + phoneH / 2)
        canvas.drawRoundRect(rect, 8 * dp, 8 * dp, stroke)
        canvas.drawLine(rect.centerX() - 5 * dp, rect.bottom - 7 * dp, rect.centerX() + 5 * dp, rect.bottom - 7 * dp, stroke)

        // Aradaki çizgi.
        val lineY = cy - 6 * dp
        val start = macLeft + macW + 16 * dp
        val end = phoneRight - phoneW - 16 * dp
        val mid = (start + end) / 2
        when (state) {
            State.OFF -> {
                stroke.color = rule
                val gap = 14 * dp
                canvas.drawLine(start, lineY, mid - gap, lineY, stroke)
                canvas.drawLine(mid + gap, lineY, end, lineY, stroke)
            }
            State.WAITING -> {
                stroke.color = lead
                stroke.pathEffect = DashPathEffect(floatArrayOf(dashOn, dashOff), -phase)
                canvas.drawLine(start, lineY, end, lineY, stroke)
                stroke.pathEffect = null
            }
            State.CONNECTED -> {
                stroke.color = ink
                canvas.drawLine(start, lineY, end, lineY, stroke)
                drawNote(canvas, mid, lineY)
            }
        }
    }

    /** Taşınan metin: köşesi kıvrık küçük sarı kâğıt. */
    private fun drawNote(canvas: Canvas, cx: Float, cy: Float) {
        val w = 26 * dp
        val h = 20 * dp
        val fold = 7 * dp
        rect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        fill.color = note
        path.rewind()
        path.apply {
            moveTo(rect.left, rect.top)
            lineTo(rect.right - fold, rect.top)
            lineTo(rect.right, rect.top + fold)
            lineTo(rect.right, rect.bottom)
            lineTo(rect.left, rect.bottom)
            close()
        }
        canvas.drawPath(path, fill)
        stroke.color = noteInk
        stroke.strokeWidth = 1.6f * dp
        canvas.drawLine(rect.left + 5 * dp, cy + 1 * dp, rect.right - 7 * dp, cy + 1 * dp, stroke)
        canvas.drawLine(rect.left + 5 * dp, cy + 5 * dp, rect.right - 11 * dp, cy + 5 * dp, stroke)
        stroke.strokeWidth = 2 * dp
    }
}
