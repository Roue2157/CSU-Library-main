package cn.seatnote.local

import android.animation.*
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.view.*
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.TextView

// Native adaptation of UI Moments, gallery/originals/actions.html and interaction.css.
// Copyright (c) 2026 guanmo-ai. See res/raw/ui_moments_license.txt.
enum class Pill { SOLID, RAISED, NIGHT }
enum class Feedback { IDLE, BUSY, SENDING, REFRESHED }

private val charcoal = Color.rgb(24,24,27)
private val snow = Color.rgb(250,250,250)
private val spring = PathInterpolator(.3f,1.45f,.5f,1f)
private val fly = PathInterpolator(.5f,0f,.75f,0f)
private val settle = PathInterpolator(.16f,1f,.3f,1f)

/** Native click and focus handling. An animation can never activate an action. */
class MomentButton(
    context: Context, title: String, private val icon: Symbol? = null,
    private val variant: Pill = Pill.SOLID, compact: Boolean = false,
    private val feedback: Feedback = Feedback.IDLE, iconDp: Int = 18
) : TextView(context) {
    private val unit = resources.displayMetrics.density
    private val solid = variant == Pill.SOLID
    private val night = variant == Pill.NIGHT
    private val onlyIcon = title.isEmpty()
    private val busy = feedback == Feedback.BUSY || feedback == Feedback.SENDING
    private val foregroundInk = if (solid || night) snow else charcoal
    private val surface = when (variant) {
        Pill.SOLID -> charcoal
        Pill.RAISED -> PAPER
        Pill.NIGHT -> Color.rgb(35,35,38)
    }
    private val inset = context.dp(if (onlyIcon || compact && !solid) 4 else 1)
    private val glyphSize = context.dp(iconDp)
    private val gap = if (onlyIcon) 0 else context.dp(if (compact) 6 else 9)
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeJoin=Paint.Join.ROUND
        strokeCap=Paint.Cap.ROUND
    }
    private val check = Path()
    private var motion: ValueAnimator? = null
    private var elapsed = Float.MAX_VALUE
    private var angle = 0f
    private var introduced = false

    init {
        text = title
        type(14,foregroundInk)
        if (!onlyIcon) contentDescription = title
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf()),
            intArrayOf(if (busy) foregroundInk else Color.rgb(100,100,110),foregroundInk)))
        val side = context.dp(when {
            onlyIcon -> 0
            compact -> 10
            else -> 20
        })
        val extra = if (onlyIcon || (icon==null && !busy)) 0 else glyphSize + gap
        val vertical = context.dp(if(onlyIcon) 0 else 10)
        setPadding(side+extra,vertical,side,vertical)
        gravity = Gravity.CENTER
        minHeight = context.dp(48)
        minWidth = context.dp(if (solid && !compact) 120 else 48)
        isEnabled = !busy
        isClickable = true
        isFocusable = true
        setDefaultFocusHighlightEnabled(false)
        background = null
        elevation = unit * if (solid) 2f else 3f
        outlineProvider = object:ViewOutlineProvider() {
            override fun getOutline(view:View, outline:Outline) {
                val x = if (onlyIcon) inset else 0
                outline.setRoundRect(x,inset,view.width-x,view.height-inset,view.height*.5f)
            }
        }
        if (ValueAnimator.areAnimatorsEnabled()) {
            fun squeeze(size:Float, opacity:Float, ms:Long) = ObjectAnimator.ofPropertyValuesHolder(this,
                PropertyValuesHolder.ofFloat(View.SCALE_X,size),
                PropertyValuesHolder.ofFloat(View.SCALE_Y,size),
                PropertyValuesHolder.ofFloat(View.ALPHA,opacity)
            ).apply { duration=ms; interpolator=spring }
            stateListAnimator = StateListAnimator().apply {
                addState(intArrayOf(android.R.attr.state_enabled,android.R.attr.state_pressed),
                    squeeze(.95f,.78f,100))
                addState(intArrayOf(android.R.attr.state_enabled,android.R.attr.state_hovered),
                    squeeze(1f,.91f,180))
                addState(intArrayOf(),squeeze(1f,1f,300))
            }
        }
    }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"

    override fun onVisibilityAggregated(isVisible:Boolean) {
        super.onVisibilityAggregated(isVisible)
        motion?.cancel()
        motion=null
        elapsed=Float.MAX_VALUE
        if (!isVisible || !ValueAnimator.areAnimatorsEnabled() || feedback==Feedback.IDLE) return
        val intro = !introduced && feedback!=Feedback.BUSY
        if (!busy && !intro) return
        introduced=true
        motion = ValueAnimator.ofFloat(0f,360f).apply {
            duration = if (busy) 700 else 1600
            repeatCount = if (busy) ValueAnimator.INFINITE else 0
            interpolator=LinearInterpolator()
            addUpdateListener {
                if (intro) elapsed=it.currentPlayTime.toFloat()
                angle=it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        motion?.cancel()
        motion=null
        super.onDetachedFromWindow()
    }

    override fun onDraw(c:Canvas) {
        val x = if (onlyIcon) inset.toFloat() else 0f
        val y = inset.toFloat()
        val radius = height/2f-y
        brush.style=Paint.Style.FILL
        brush.color=when {
            !isEnabled && !busy -> Color.rgb(239,239,242)
            isPressed && !ValueAnimator.areAnimatorsEnabled() -> if (variant==Pill.RAISED) Color.LTGRAY else Color.DKGRAY
            else -> surface
        }
        c.drawRoundRect(x,y,width-x,height-y,radius,radius,brush)
        brush.style=Paint.Style.STROKE
        val focus = isFocused && !isInTouchMode
        brush.color=when {
            focus -> if(night || solid) YELLOW else BLUE
            night -> 0x33ffffff
            else -> 0x2418181b
        }
        brush.strokeWidth=unit * if (focus) 2.5f else 1f
        val offset = brush.strokeWidth/2
        c.drawRoundRect(x+offset,y+offset,width-x-offset,height-y-offset,radius,radius,brush)
        super.onDraw(c)
        if (icon==null && !busy) return
        // Keep the whole icon/label group centred even in a full-width dialog.
        val lineWidth = layout?.let { l -> (0 until l.lineCount).maxOfOrNull { l.getLineWidth(it) } } ?: 0f
        val center = if(onlyIcon) width*.5f else (width-lineWidth-gap)*.5f
        c.save()
        c.translate(center,height/2f)
        brush.color=currentTextColor
        if (feedback==Feedback.SENDING && elapsed < 560f) {
            val progress=fly.getInterpolation(elapsed/560f)
            val launch=((progress-.2f)/.8f).coerceAtLeast(0f)
            val pull=(progress/.2f).coerceAtMost(1f)
            c.translate((-4*pull+74*launch)*unit,(3*pull-49*launch)*unit)
            c.rotate(8*pull-22*launch)
            c.scale(1-.5f*launch,1-.5f*launch)
            brush.alpha=(255*(1-launch)).toInt()
            symbol(c,Symbol.PLANE)
        } else if (busy) {
            brush.strokeWidth=unit*2f
            brush.alpha=60
            c.drawCircle(0f,0f,8*unit,brush)
            brush.alpha=255
            c.drawArc(-8*unit,-8*unit,8*unit,8*unit,angle-90f,220f,false,brush)
        } else if (feedback==Feedback.REFRESHED && elapsed<1600f) {
            val p=settle.getInterpolation((elapsed/350f).coerceAtMost(1f))
            val a=(p*3).coerceAtMost(1f)
            val b=((p*3-1)/2).coerceAtLeast(0f)
            check.rewind()
            check.moveTo(-6*unit,0f)
            check.lineTo((-6+4*a)*unit,4*a*unit)
            if(b>0) check.lineTo((-2+9*b)*unit,(4-9*b)*unit)
            brush.strokeWidth=2.2f*unit
            c.drawPath(check,brush)
        } else icon?.let { symbol(c,it) }
        c.restore()
    }

    private fun symbol(c:Canvas, type:Symbol) {
        val scale=glyphSize/24f
        c.scale(scale,scale)
        c.translate(-12f,-12f)
        brush.strokeWidth=2.04f
        drawSymbol(c,type,brush)
    }
}

fun Context.action(title:String, icon:Symbol?=null, compact:Boolean=false,
                   feedback:Feedback=Feedback.IDLE, doIt:()->Unit) =
    MomentButton(this,title,icon,Pill.SOLID,compact,feedback).apply { setOnClickListener { doIt() } }

fun Context.link(title:String, icon:Symbol?=null, dark:Boolean=false, compact:Boolean=true,
                 feedback:Feedback=Feedback.IDLE, doIt:()->Unit) =
    MomentButton(this,title,icon,if(dark) Pill.NIGHT else Pill.RAISED,compact,feedback)
        .apply { setOnClickListener { doIt() } }

fun Context.iconButton(icon:Symbol, name:String, size:Int=20, dark:Boolean=false, action:()->Unit):View =
    MomentButton(this,"",icon,if(dark) Pill.NIGHT else Pill.RAISED,iconDp=size).apply {
        contentDescription=name
        setOnClickListener { action() }
    }
