package cn.seatnote.local

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.graphics.drawable.*
import android.os.Build
import android.util.TypedValue
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
const val INK = Color.BLACK
const val PAPER = Color.WHITE
const val RED = Color.RED
const val BLUE = Color.BLUE
const val YELLOW = Color.YELLOW
val OCHRE = Color.rgb(108,59,0)

fun Context.dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
fun Context.sp(n: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, n.toFloat(), resources.displayMetrics)
fun View.pad(x:Int, y:Int, r:Int=x, b:Int=y) =
    setPadding(context.dp(x), context.dp(y), context.dp(r), context.dp(b))

/** dp for the design grid, sp for readable type. Both panels share the same gutters. */
class Grid(context: Context) {
    val width = context.resources.configuration.screenWidthDp.coerceAtMost(1440)
    private val font = context.resources.configuration.fontScale
    val compact = width < 360
    val split = width >= 720 && width / font >= 690
    val gutter = when { compact -> 16; width >= 600 -> 32; else -> 24 }
    val gap = if (compact) 16 else 24
    val inset = if (split || width >= 600) 32 else gutter
    val section = when { width >= 1200 -> 192; width >= 600 -> 48; else -> 32 }
    val stack = (if (split) width/2 else width) / font < 315
    val large = font >= 1.35f
    val short = if (split) context.resources.configuration.screenHeightDp < 375
        else context.resources.configuration.screenHeightDp < 760 || stack || large
    fun step(px: Int, context: Context) = (px - 2 * context.dp(gutter) + context.dp(gap)) / 12f
}

fun Context.face(heavy: Boolean = false) = resources.getFont(if (heavy) R.font.inter_black else R.font.inter_bold)

fun TextView.type(size: Int, color: Int = INK, heavy: Boolean = false, tracked: Boolean = false) {
    typeface = context.face(heavy)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
    setTextColor(color)
    includeFontPadding = false
    letterSpacing = when {
        tracked -> .10f
        size >= 160 -> -.045f
        size >= 80 -> -.035f
        size >= 40 -> -.02f
        else -> 0f
    }
    val leading = when {
        size >= 160 -> .88f
        size >= 80 -> .92f
        size >= 40 -> .98f
        size >= 24 -> 1.1f
        size >= 18 -> 1.5f
        else -> 1.3f
    }
    // Inter delegates Han ideographs to the Android CJK face.
    setLineSpacing(textSize * leading - paint.fontSpacing, 1f)
}

fun Context.label(value: String, size: Int = 14, color: Int = INK, heavy: Boolean = false,
                  tracked: Boolean = false) = TextView(this).apply {
    text = value
    type(size, color, heavy, tracked)
}

fun Context.box(fill:Int, border:Int = Color.TRANSPARENT, width:Int = 2): Drawable =
    GradientDrawable().apply {
        setColor(fill)
        if (border != Color.TRANSPARENT) setStroke(dp(width), border)
        cornerRadius = 0f
    }

fun View.tap(onDark: Boolean = false, action: () -> Unit) {
    val outline = if (onDark) YELLOW else BLUE
    setDefaultFocusHighlightEnabled(false)
    foreground = StateListDrawable().apply {
        for (attr in intArrayOf(android.R.attr.state_focused, android.R.attr.state_hovered, android.R.attr.state_pressed))
            addState(intArrayOf(attr), context.box(Color.TRANSPARENT,outline))
        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
    }
    isFocusable = true
    setOnClickListener { action() }
}

fun Context.row() = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    clipChildren = false
}
fun Context.column() = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    clipChildren = false
    clipToPadding = false
}
fun LinearLayout.put(child: View, w:Int=MATCH, h:Int=WRAP, weight:Float=0f,
                     top:Int=0, left:Int=0, right:Int=0) {
    val lp = LinearLayout.LayoutParams(if(w>0)context.dp(w) else w, if(h>0)context.dp(h) else h, weight)
    lp.setMargins(context.dp(left),context.dp(top),context.dp(right),0)
    addView(child, lp)
}
fun LinearLayout.space() = put(Space(context),0,1,1f)
fun LinearLayout.rule(top:Int=0, color:Int=INK, thickness:Int=2) =
    put(View(context).apply {setBackgroundColor(color)}, MATCH, thickness, top=top)

fun Activity.content(body: View, background:Int=PAPER) {
    val root = FrameLayout(this)
    root.setBackgroundColor(background)
    root.addView(body, FrameLayout.LayoutParams(MATCH, MATCH))
    if (Build.VERSION.SDK_INT >= 30) {
        window.setDecorFitsSystemWindows(false)
        root.setOnApplyWindowInsetsListener { v, wi ->
            val i = wi.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                or WindowInsets.Type.ime())
            v.setPadding(i.left,i.top,i.right,i.bottom)
            WindowInsets.CONSUMED
        }
    }
    setContentView(root)
}
fun Context.toast(message:String) = Toast.makeText(this,message,Toast.LENGTH_SHORT).show()

enum class Symbol { GEAR, BOOK, PENCIL, PLUS, UP, DOWN, DELETE, ARROW, CLOCK, BACK, CLOSE, REFRESH, CHAIR, INFO, LINK, PLANE, CHECK, PLAY, BELL, PROBE }
class Glyph(context:Context, val symbol:Symbol, val color:Int, val size:Int) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style=Paint.Style.STROKE
        strokeJoin=Paint.Join.MITER
        strokeCap=Paint.Cap.SQUARE
        strokeWidth=2.3f
        color=this@Glyph.color
    }
    override fun onDraw(c: Canvas) {
        val unit = minOf(width,height,context.dp(size))/24f
        c.save()
        c.translate(width/2f-12*unit,height/2f-12*unit)
        c.scale(unit,unit)
        drawSymbol(c,symbol,p)
        c.restore()
    }
}

internal fun drawSymbol(c:Canvas,symbol:Symbol,p:Paint) {
    fun line(x:Int,y:Int,u:Int,v:Int) = c.drawLine(x.toFloat(),y.toFloat(),u.toFloat(),v.toFloat(),p)
    fun path(vararg xy: Int) {
        val a=Path()
        a.moveTo(xy[0].toFloat(),xy[1].toFloat())
        for(i in 2 until xy.size step 2) a.lineTo(xy[i].toFloat(),xy[i+1].toFloat())
        c.drawPath(a,p)
    }
    when(symbol) {
        Symbol.PLANE -> {
            path(21,3,15,21,11,13,3,9,21,3)
            line(11,13,21,3)
        }
        Symbol.CHECK -> path(5,12,10,17,19,7)
        Symbol.PLAY -> path(6,4,20,12,6,20,6,4)
        Symbol.BELL -> {
            c.drawPath(Path().apply {
                moveTo(4f,17f); quadTo(6f,15f,6f,9f)
                cubicTo(6f,1f,18f,1f,18f,9f)
                quadTo(18f,15f,20f,17f); close()
            },p)
            c.drawArc(10f,17f,14f,21f,20f,140f,false,p)
        }
        Symbol.PROBE -> {
            c.drawPath(Path().apply {
                moveTo(12f,2f); lineTo(20f,5f); lineTo(20f,11f)
                quadTo(20f,18f,12f,22f); quadTo(4f,18f,4f,11f)
                lineTo(4f,5f); close()
            },p)
            path(8,11,11,14,16,9)
        }
        Symbol.BOOK -> {
            path(2,4,7,4,12,7,17,4,22,4,22,18,17,18,12,21,7,18,2,18,2,4)
            line(12,7,12,21)
        }
        Symbol.GEAR -> {
            c.drawCircle(12f,12f,3f,p)
            val gear=Path()
            for (i in 0 until 32) {
                val angle = Math.PI*i/16 - Math.PI/32
                val r = if(i % 4 < 2) 10.0 else 8.0
                val x=(12+r*kotlin.math.cos(angle)).toFloat()
                val y=(12+r*kotlin.math.sin(angle)).toFloat()
                if (i == 0) gear.moveTo(x,y) else gear.lineTo(x,y)
            }
            gear.close()
            c.drawPath(gear,p)
        }
        Symbol.PENCIL -> {path(4,16,17,3,21,7,8,20,3,21,4,16);line(14,6,18,10)}
        Symbol.PLUS -> {line(12,5,12,19);line(5,12,19,12)}
        Symbol.UP -> path(6,15,12,9,18,15)
        Symbol.DOWN -> path(6,9,12,15,18,9)
        Symbol.DELETE -> {path(5,7,6,21,18,21,19,7);line(3,6,21,6);path(9,6,9,3,15,3,15,6);line(10,10,10,17);line(14,10,14,17)}
        Symbol.ARROW -> {line(3,12,21,12);path(15,6,21,12,15,18)}
        Symbol.CLOCK -> {c.drawCircle(12f,12f,9f,p);path(12,6,12,12,16,14)}
        Symbol.BACK -> path(15,5,8,12,15,19)
        Symbol.CLOSE -> {line(5,5,19,19);line(5,19,19,5)}
        Symbol.REFRESH -> {c.drawArc(3f,3f,21f,21f,-35f,-290f,false,p);path(15,7,20,7,20,2)}
        Symbol.CHAIR -> {
            c.drawRect(6f,3f,18f,12f,p)
            c.drawRect(3f,12f,21f,17f,p)
            line(6,17,5,21);line(18,17,19,21)
        }
        Symbol.INFO -> {c.drawCircle(12f,12f,9f,p);line(12,11,12,16);line(12,7,12,8)}
        Symbol.LINK -> {path(13,4,20,4,20,11);line(20,4,10,14);path(9,5,4,5,4,20,19,20,19,15)}
    }
}
fun Context.glyph(symbol:Symbol, color:Int=INK, size:Int=24) = Glyph(this,symbol,color,size)
