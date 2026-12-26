package cn.seatnote.local

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.CompoundButton

/** UI Moments · Ink Switch, drawn in the original 84 × 46 coordinate space. */
class InkSwitch(context: Context, private val dark: Boolean, checked: Boolean, previous: Boolean?) :
    CompoundButton(context) {
    private val ink = if (dark) 0xfffafafa.toInt() else 0xff18181b.toInt()
    private val rail = if (dark) 0xff414146.toInt() else 0xffe6e6e7.toInt()
    private val raised = if (dark) 0xff232326.toInt() else PAPER
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = Path().apply { addRoundRect(0f,0f,84f,46f,23f,23f,Path.Direction.CW) }
    private val dot = Path().apply {
        addRoundRect(-6f,-6f,6f,6f,floatArrayOf(6f,7f,6f,7f,6f,5f,6f,5f),Path.Direction.CW)
    }
    private var animateChange = previous != null && previous != checked
    private var motion: ValueAnimator? = null
    private var elapsed = 680f

    init {
        buttonDrawable = null
        background = null
        stateListAnimator = null
        minimumWidth = context.dp(72)
        minimumHeight = context.dp(48)
        isFocusable = true
        setDefaultFocusHighlightEnabled(false)
        isChecked = checked
    }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.Switch"

    // CompoundButton handles click and keyboard input. Only animate a change that
    // the owner has actually accepted, never the provisional toggle before consent.
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animateChange) return
        animateChange = false
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val length = if (isChecked) 640L else 680L
        elapsed = 0f
        motion = ValueAnimator.ofFloat(0f,length.toFloat()).apply {
            duration = length
            interpolator = LinearInterpolator()
            addUpdateListener { elapsed = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        motion?.cancel()
        motion = null
        elapsed = 680f
        super.onDetachedFromWindow()
    }

    private fun phase(ms: Int, delay: Int = 0) = ((elapsed-delay)/ms).coerceIn(0f,1f)

    override fun onDraw(c: Canvas) {
        val u = minOf(width/94f,height/60f,resources.displayMetrics.density*64f/84f)
        val on = isChecked
        c.save()
        c.translate(width/2f-42*u,height/2f-23*u)
        c.scale(u,u)
        brush.style = Paint.Style.FILL
        brush.color = rail
        c.drawPath(track,brush)
        c.save()
        c.clipPath(track)
        brush.color = ink
        val fill = if (on) expand.getInterpolation(phase(640)) else drain.getInterpolation(phase(460))
        val radius = if (on) {
            if (fill < .18f) 14f*fill/.18f else 14f+66f*(fill-.18f)/.82f
        } else {
            if (fill < .7f) 80f-62f*fill/.7f else 18f*(1f-fill)/.3f
        }
        c.drawCircle(if (on) 23f else 61f,23f,radius,brush)
        if (on && elapsed < 560f) for (i in 0..2) {
            val t = spray.getInterpolation(phase(460,40+30*i))
            val fade = ((t-.55f)/.45f).coerceAtLeast(0f)
            val d = (t/.55f).coerceAtMost(1f) + .25f*fade
            brush.color = ink
            brush.alpha = (255*(1f-fade)).toInt().coerceIn(0,255)
            c.drawCircle(23f+dx[i]*d,23f+(i-1)*12.12f*d,2.5f*(1f-.1f*d)*(1f-fade),brush)
        }
        c.restore()
        if (!on) {
            brush.style = Paint.Style.STROKE
            brush.strokeWidth = 1.4f
            brush.color = if (dark) 0xff84848b.toInt() else 0xff898990.toInt()
            c.drawPath(track,brush)
        }

        val pos = spring.getInterpolation(phase(520))
        val t = squash.getInterpolation(phase(520))
        val stretch = (1f-kotlin.math.abs(t-.32f)/.36f).coerceAtLeast(0f).coerceAtMost(t/.32f)
        val rebound = (1f-kotlin.math.abs(t-.68f)/.32f).coerceAtLeast(0f)
        c.save()
        c.translate(23f + 38f*(if (on) pos else 1f-pos),23f)
        c.scale(1f+.3f*stretch-.06f*rebound,1f-.16f*stretch+.06f*rebound)
        brush.style = Paint.Style.FILL
        brush.color = raised
        c.drawCircle(0f,0f,18f,brush)
        val size = if (on) (1f-spring.getInterpolation(phase(220))).coerceAtLeast(0f)
            else spring.getInterpolation(phase(420,260))
        c.scale(size,size)
        brush.color = ink
        c.drawPath(dot,brush)
        c.restore()
        if (isPressed || isHovered || isFocused) {
            brush.style = Paint.Style.STROKE
            brush.strokeWidth = if (isPressed) 4f else 2.5f
            brush.color = if (dark) YELLOW else BLUE
            c.drawRoundRect(-3f,-3f,87f,49f,26f,26f,brush)
        }
        c.restore()
    }

    private companion object {
        val spring = PathInterpolator(.3f,1.45f,.5f,1f)
        val squash = PathInterpolator(.3f,.7f,.4f,1f)
        val expand = PathInterpolator(.2f,.75f,.25f,1f)
        val drain = PathInterpolator(.5f,0f,.3f,1f)
        val spray = PathInterpolator(.2f,.8f,.3f,1f)
        val dx = floatArrayOf(11f,26f,15f)
    }
}
