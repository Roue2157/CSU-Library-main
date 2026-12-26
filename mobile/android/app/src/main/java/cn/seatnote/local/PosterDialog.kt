package cn.seatnote.local

import android.app.Activity
import android.app.Dialog
import android.content.DialogInterface
import android.graphics.Canvas
import android.graphics.Paint
import android.view.*
import android.widget.*

private typealias Click = (DialogInterface,Int)->Unit

/** Preserve the same actions and cancellation behaviour for every app-owned prompt. */
class PosterDialog(private val host:Activity) {
    private var heading=""
    private var detail:String?=null
    private var extra:View?=null
    private var accept:String?=null
    private var positiveIcon:Symbol?=null
    private var cancel:String?=null
    private var auxiliary:String?=null
    private var yes:Click?=null
    private var no:Click?=null
    private var more:Click?=null
    fun setActionIcon(icon:Symbol)=apply{positiveIcon=icon}
    fun setTitle(text:String)=apply{heading=text}
    fun setMessage(text:String)=apply{detail=text}
    fun setView(view:View)=apply{extra=view}
    fun setPositiveButton(text:String, onClick:Click?)=apply{accept=text;yes=onClick}
    fun setNegativeButton(text:String, onClick:Click?)=apply{cancel=text;no=onClick}
    fun setNeutralButton(text:String, onClick:Click?)=apply{auxiliary=text;more=onClick}

    class Panel(host: Activity): Dialog(host, R.style.PosterDialog) {
        lateinit var positive:MomentButton
        override fun onStart() {
            super.onStart()
            window?.apply {
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT)
                setDimAmount(0f)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
        }
    }

    fun create():Panel {
        val dialog=Panel(host)
        dialog.setTitle(heading)
        val grid=Grid(host)
        val root=FrameLayout(host).apply {
            setBackgroundColor(PAPER)
            setOnClickListener {dialog.cancel()}
            isFocusable=false
        }
        val scroll=ScrollView(host).apply { isVerticalScrollBarEnabled=false }
        val body=host.column().apply {
            pad(grid.gutter,24)
            isClickable=true
            isFocusable=false
        }
        val top=host.row()
        top.put(host.label(heading,24).apply {
            if(android.os.Build.VERSION.SDK_INT>=28) isAccessibilityHeading=true
        },0,WRAP,1f)
        top.put(object:View(host) {
            val brush=Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c:Canvas) {
                val u=width/56f
                brush.color=RED
                c.drawCircle(u*20,u*20,20*u,brush)
                brush.color=BLUE
                c.drawRect(28*u,20*u,56*u,48*u,brush)
            }
        },56,48,left=16)
        body.put(top)
        body.rule(16)
        detail?.let { body.put(host.label(it,if(grid.large)14 else 18),top=24) }
        extra?.let {body.put(it,top=24)}
        fun choose(which:Int, listener:Click?) {
            if (!dialog.isShowing) return
            dialog.dismiss()
            listener?.invoke(dialog,which)
        }
        dialog.positive=host.action(accept ?: "确认",positiveIcon) {choose(DialogInterface.BUTTON_POSITIVE,yes)}
        body.put(dialog.positive,top=24)
        val row=host.row()
        auxiliary?.let {text->
            row.put(host.link(text,Symbol.LINK){choose(DialogInterface.BUTTON_NEUTRAL,more)},WRAP)
        }
        row.space()
        cancel?.let {text->
            row.put(host.link(text,compact=false) {choose(DialogInterface.BUTTON_NEGATIVE,no)},WRAP)
        }
        if (cancel!=null || auxiliary!=null) body.put(row,top=8)
        scroll.addView(body,FrameLayout.LayoutParams(MATCH,WRAP))
        root.addView(scroll,FrameLayout.LayoutParams(if(grid.width>560) host.dp(560) else MATCH,
            WRAP,Gravity.CENTER))
        dialog.setContentView(root)
        return dialog
    }
    fun show()=create().apply {show()}
}
