package cn.seatnote.local

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.*
import android.widget.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Keep the actual ink inside the allotted columns, including dates made of wide digits. */
class PosterDigits(context: Context, val value: String, private val maximum: Int,
                   color: Int, private val leading: Float, private val tracking: Float) : View(context) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = context.face(true)
        this.color = color
        letterSpacing = tracking
    }
    private val ink = RectF()
    private val outline = Path()
    private fun measureInk() {
        outline.rewind()
        brush.getTextPath(value,0,value.length,0f,0f,outline)
        outline.computeBounds(ink,true)
    }
    init { contentDescription = value }
    override fun onMeasure(widthSpec:Int, heightSpec:Int) {
        val available = MeasureSpec.getSize(widthSpec)
        brush.textSize = context.sp(maximum)
        measureInk()
        val limit=(available-4).coerceAtLeast(1)
        if (ink.width()>limit) {
            brush.textSize *= limit/ink.width()
            measureInk()
        }
        setMeasuredDimension(resolveSize(kotlin.math.ceil(ink.width()).toInt()+4,widthSpec),
            resolveSize(maxOf(kotlin.math.ceil(ink.height()).toInt()+4,(brush.textSize*leading).roundToInt()),heightSpec))
    }
    override fun onDraw(c:Canvas) {
        c.save()
        c.translate(2f-ink.left, (height-ink.height())/2f-ink.top)
        c.drawPath(outline,brush)
        c.restore()
    }
}

/** Absolute positions share a twelve-column scaffold. Art is painted before all text. */
class BookingPoster(context: Context, day: LocalDate, title: String, icon: Symbol,
                    feedback: Feedback, refresh: View, book:()->Unit) :
    ViewGroup(context) {
    private val status=refresh
    private val grid=Grid(context)
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG)
    private val triangle=Path()
    private var step=0f
    private var center=0f
    private var unit=0f
    private var hoverAngle=0f
    private var turn:ValueAnimator?=null
    private var hoverTarget=0f
    private val dayText=day.format(DateTimeFormatter.ofPattern("M月d日 E",Locale.CHINA))
    private val dateLine=context.row().apply {
        put(context.label("明天",14,OCHRE,tracked=true).apply {
            pad(8,4)
            setBackgroundColor(YELLOW)
        }, WRAP)
        put(context.label(day.format(DateTimeFormatter.ofPattern("EEEE",Locale.CHINA)),14,
            tracked=true),WRAP,left=16)
    }
    private val date = PosterDigits(context,day.format(DateTimeFormatter.ofPattern("MM.dd", Locale.ROOT)),
        160,INK,.88f,-.045f).apply {contentDescription = dayText}
    private val campus = context.label("潇湘校区馆",24)
    private val call = context.action(title,icon,compact=grid.compact || grid.large,feedback=feedback,doIt=book).apply {
        contentDescription = "$title，明天 $dayText，潇湘校区馆"
    }
    init {
        setWillNotDraw(false)
        setBackgroundColor(PAPER)
        addView(dateLine)
        addView(date)
        addView(campus)
        addView(call)
        addView(status)
    }
    private fun atMost(n:Int) = MeasureSpec.makeMeasureSpec(n.coerceAtLeast(1),MeasureSpec.AT_MOST)
    private val anyHeight = MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED)
    private val gutter get() = context.dp(grid.gutter)
    private val padY get() = context.dp(if(grid.compact) 24 else 32)
    override fun onMeasure(widthSpec:Int,heightSpec:Int) {
        val w=MeasureSpec.getSize(widthSpec)
        step=grid.step(w,context)
        val available=(step*7.5f).toInt()-context.dp(grid.gap)
        val limit=atMost(available)
        dateLine.measure(limit,anyHeight)
        date.measure(limit,anyHeight)
        campus.measure(limit,anyHeight)
        val buttonWidth = minOf(available,context.dp(if(grid.large) 200 else 160))
        call.measure(MeasureSpec.makeMeasureSpec(buttonWidth.coerceAtLeast(1),MeasureSpec.EXACTLY),anyHeight)
        status.measure(MeasureSpec.makeMeasureSpec(buttonWidth.coerceAtLeast(1),MeasureSpec.EXACTLY),anyHeight)
        val h=padY+context.dp(16)+status.measuredHeight+dateLine.measuredHeight+date.measuredHeight+campus.measuredHeight+
            call.measuredHeight+context.dp(8+8+24+8)
        setMeasuredDimension(w,resolveSize(h,heightSpec))
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int) {
        var y=padY
        fun place(v:View,gap:Int) {
            y+=context.dp(gap)
            v.layout(gutter,y,gutter+v.measuredWidth,y+v.measuredHeight)
            y+=v.measuredHeight
        }
        place(dateLine,0)
        place(date,8)
        place(campus,8)
        place(call,24)
        place(status,8)
        unit=minOf(step,height/9.25f)
        center=gutter+step*10f
    }
    override fun onDraw(c:Canvas) {
        val u=unit
        if (u <= 0f) return
        val mid=height*.5f
        val cx=center
        val cy=mid-1.35f*u
        brush.color=RED
        c.drawCircle(cx,cy,2.75f*u,brush)
        val bx=cx-1.25f*u
        val by=mid+1.45f*u
        brush.color=BLUE
        c.save()
        c.rotate(-9f + hoverAngle,bx,by)
        c.drawRect(bx-1.86f*u,by-1.86f*u,bx+1.86f*u,by+1.86f*u,brush)
        c.restore()
        val tx=cx+0.6f*u
        val ty=mid+2.7f*u
        brush.color=YELLOW
        triangle.rewind()
        triangle.moveTo(tx,ty-1.6f*u)
        triangle.lineTo(tx+1.5f*u,ty+1.05f*u)
        triangle.lineTo(tx-1.5f*u,ty+1.05f*u)
        triangle.close()
        c.save()
        c.rotate(hoverAngle,tx,ty)
        c.drawPath(triangle,brush)
        c.restore()
    }
    override fun onHoverEvent(event:MotionEvent):Boolean {
        val dest=if(event.action!=MotionEvent.ACTION_HOVER_EXIT && event.x>center-2.5f*unit) 3f else 0f
        if (ValueAnimator.areAnimatorsEnabled() && hoverTarget!=dest) {
            hoverTarget=dest
            turn?.cancel()
            turn=ValueAnimator.ofFloat(hoverAngle,dest).apply {
                duration=120
                addUpdateListener { hoverAngle=it.animatedValue as Float; invalidate() }
                start()
            }
        }
        return true
    }
    override fun onDetachedFromWindow() {
        turn?.cancel()
        super.onDetachedFromWindow()
    }
}
