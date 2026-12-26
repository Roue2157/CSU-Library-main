package cn.seatnote.local

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.net.http.SslError
import android.os.*
import android.view.*
import android.webkit.*
import android.widget.*
import android.window.OnBackInvokedDispatcher
import org.json.JSONArray
import org.json.JSONObject

class LibraryActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var body: FrameLayout
    private lateinit var address: TextView
    private lateinit var hint: TextView
    private lateinit var progress: ProgressBar
    private lateinit var errorPanel: ScrollView
    private lateinit var errorText: TextView
    private val checker by lazy { assets.open("seat_view.js").bufferedReader().use { it.readText() } }
    private val favorites by lazy { Preferences(this).seats }
    private val loop = Handler(Looper.getMainLooper())
    private var active = false
    private var loginPageShown = false
    private var sessionObserved = false
    private val monitor by lazy { LoginMonitor(this) }
    private var generation = 0
    private var reading = false
    private var failed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val root = column()
        val bar = row().apply { pad(0,8) }
        bar.put(iconButton(Symbol.BACK,"后退"){ back() },48,48)
        val center = column()
        center.put(label("学校官网",18))
        address = label("libzw.csu.edu.cn",14)
        center.put(address,top=4)
        bar.put(center,0,WRAP,1f)
        bar.put(iconButton(Symbol.REFRESH,"重新打开官网",19){ loadHome() },48,48)
        bar.put(iconButton(Symbol.CLOSE,"关闭查座",20){finish()},48,48)
        root.put(bar)
        progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal)
        progress.progressTintList=android.content.res.ColorStateList.valueOf(BLUE)
        progress.progressBackgroundTintList=android.content.res.ColorStateList.valueOf(PAPER)
        progress.max=100
        root.rule()
        root.put(progress,h=4)
        body=FrameLayout(this)
        body.setBackgroundColor(Color.WHITE)
        body.addView(label("正在准备学校网页…",18).apply { gravity=Gravity.CENTER })
        val errorBody = column().apply {pad(Grid(this@LibraryActivity).inset,24);gravity=Gravity.CENTER}
        errorBody.put(glyph(Symbol.INFO,INK,31),48,48)
        errorBody.put(label("官网暂时无法打开",24).apply{ gravity=Gravity.CENTER },top=16)
        errorText=label("",14,INK).apply{gravity=Gravity.CENTER}
        errorBody.put(errorText,top=16)
        errorBody.put(action("重新打开",Symbol.REFRESH){loadHome()},top=24)
        errorBody.put(link("回到首页",Symbol.BACK){finish()},top=16)
        errorPanel = ScrollView(this).apply {
            setBackgroundColor(PAPER)
            isFillViewport=true
            isVerticalScrollBarEnabled=false
            addView(errorBody, FrameLayout.LayoutParams(MATCH,WRAP))
            visibility=View.GONE
        }
        body.addView(errorPanel,FrameLayout.LayoutParams(MATCH,MATCH))
        root.put(body,MATCH,0,1f)
        root.rule()
        val status = row().apply {pad(16,8)}
        hint=label("打开官网后，请使用学校统一身份认证。",14,INK)
        hint.maxLines=3
        hint.ellipsize=android.text.TextUtils.TruncateAt.END
        status.put(hint,0,WRAP,1f)
        status.put(action("常用座位",compact=true){ showSeats() },WRAP,WRAP,left=16)
        root.put(status)
        content(root,Color.WHITE)
        if(Build.VERSION.SDK_INT>=33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT) {back()}
        }
        WebEngine.start(applicationContext) { ready ->
            if (!isDestroyed && !isFinishing) {
                if (ready) openBrowser() else unavailable()
            }
        }
    }

    private fun unavailable() {
        failed=true
        errorPanel.visibility=View.VISIBLE
        errorText.text="无法启动网页组件，请检查 Android 系统 WebView 是否可用。"
        hint.text="请更新系统网页组件后再试。"
    }

    private fun openBrowser() {
        if (::web.isInitialized) return
        try {
            web=WebView(this)
            body.addView(web, 1, FrameLayout.LayoutParams(MATCH,MATCH))
            configure()
            loadHome()
        } catch (_: RuntimeException) {
            unavailable()
        }
    }

    private fun configure() {
        WebEngine.configure(web)
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view:WebView, n:Int) {
                progress.progress=n
                progress.visibility=if(n>=100 || failed) View.INVISIBLE else View.VISIBLE
            }
        }
        web.webViewClient=object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view:WebView, request:WebResourceRequest):Boolean {
                if (!request.isForMainFrame || Plan.host(request.url.toString())!=null) return false
                toast("仅支持学校统一认证和图书馆官网")
                return true
            }
            override fun onPageStarted(view:WebView, url:String?, favicon:Bitmap?) {
                generation++
                reading=false
                val host=Plan.host(url)
                if(host==null) {
                    view.stopLoading()
                    fail("跳转目标不在学校登录及图书馆域名内，已停止加载。")
                    return
                }
                address.text=host
                hint.text=if(host=="ca.csu.edu.cn") "请在学校页面登录，助手不保存校园密码。" else "加载中，请稍候…"
            }
            override fun onPageFinished(view:WebView, url:String?) {
                if (failed || Plan.host(url)==null) return
                if (Plan.host(url) == "ca.csu.edu.cn") {
                    // An immediate single-sign-on redirect is not a new manual login.
                    val visit = generation
                    loop.postDelayed({
                        if (active && generation == visit && Plan.host(web.url) == "ca.csu.edu.cn") {
                            loginPageShown = true
                            sessionObserved = false
                        }
                    },1300L)
                }
                CookieManager.getInstance().flush()
                if (Plan.host(url)=="libzw.csu.edu.cn") refreshHint()
            }
            override fun onReceivedSslError(view:WebView, handler:SslErrorHandler, error:SslError) {
                handler.cancel()
                if(Plan.host(error.url)!=null) fail("学校网站证书未通过校验。请检查网络和手机时间。")
            }
            override fun onReceivedError(view:WebView,request:WebResourceRequest,error:WebResourceError) {
                if(request.isForMainFrame) fail("连接失败，请检查网络后重试。")
            }
            override fun onReceivedHttpError(view:WebView,request:WebResourceRequest,response:WebResourceResponse) {
                if(request.isForMainFrame) fail("网站返回 HTTP ${response.statusCode}，请稍后再试。")
            }
        }
    }
    private fun loadHome() {
        if (!::web.isInitialized) {
            toast("网页组件尚未就绪，请稍后重新打开查座")
            return
        }
        failed=false
        errorPanel.visibility=View.GONE
        web.visibility=View.VISIBLE
        web.loadUrl(Plan.HOME)
    }
    private fun fail(message:String) {
        failed=true
        progress.visibility=View.INVISIBLE
        web.visibility=View.GONE
        errorText.text=message
        errorPanel.visibility=View.VISIBLE
        hint.text="可以返回首页修改提醒和座位。"
    }

    private val poll = object:Runnable {
        override fun run() {
            if (!active) return
            refreshHint()
            loop.postDelayed(this,1600)
        }
    }
    private fun refreshHint() {
        if (!::web.isInitialized) return
        val current=web.url
        // Only read the official seat page. No JavaScript bridge or clicks.
        if (!active || failed || reading || Plan.host(current)!="libzw.csu.edu.cn" ||
            current?.startsWith("https://libzw.csu.edu.cn/h5/")!=true) return
        val currentGeneration=generation
        val day=Plan.tomorrow()
        reading=true
        val script="(function(){\n$checker\nreturn readSeatView('$day',${JSONArray(favorites)});})()"
        web.evaluateJavascript(script) { value ->
            if(generation!=currentGeneration) return@evaluateJavascript
            reading=false
            if (!active || failed) return@evaluateJavascript
            val screen=runCatching {JSONObject(value)}.getOrNull()
            val page = screen?.optString("page")
            if (!sessionObserved && !failed && page in setOf("home","campus","areas","seats")) {
                if (loginPageShown || page == "seats" || (page == "areas" && screen?.optJSONObject("areas")?.length() != 0)) {
                    monitor.record(LoginStatus.ACTIVE,manualLogin = loginPageShown)
                    sessionObserved = true
                    loginPageShown = false
                }
            }
            val message=when(page) {
                "home" -> "点“座位预约”，再切换至明天。"
                "login","cas" -> "请在学校页面登录。登录状态由官网管理。"
                "campus" -> if (screen.optBoolean("day")) "已显示明天，请选择潇湘校区馆。" else "请用日期右侧箭头切换到明天。"
                "areas" -> if (!screen.optBoolean("day")) "请先切换至明天，再选择区域。" else "进入目标区域，切换到“列表模式”核对座号。"
                "seats" -> describe(screen)
                "otherCampus" -> "常用座位核对仅支持潇湘校区馆。"
                else -> "当前为手动查座，操作由你确认。"
            }
            if (hint.text.toString()!=message) hint.text=message
        }
    }

    private fun describe(s:JSONObject):String {
        if (s.optString("selection")=="pending") return "已选座，尚未提交。点击官网“立即预约”将发起真实预约。"
        if (!s.optBoolean("day")) return "当前未确认次日，请检查日期。"
        if (s.optInt("count")==0) return "请切到列表模式，等待座号加载。"
        val matched=s.optJSONArray("matches")
        val row=if (matched!=null) (0 until matched.length()).map {matched.optString(it)}
            .filter {it in favorites} else emptyList()
        val head="明天 · ${s.optInt("count")} 个座号"
        return when {
            row.isNotEmpty() -> "明天 · 列表含 ${row.take(3).joinToString("、")}。空闲以官网为准。"
            favorites.isEmpty() -> "$head。可以在首页添加常用座位。"
            else -> "$head，此列表未找到常用座位。"
        }
    }
    private fun showSeats() {
        val items=favorites.mapIndexed { i, s -> "${i+1}.   $s       ${s[2]} 楼 ${s[3]} 区" }
        PosterDialog(this).setTitle("常用座位")
            .setMessage(if (items.isEmpty()) "还没有常用座位，请从首页添加。"
                else items.joinToString("\n\n")+"\n\n列表中出现座号不代表有余座。")
            .setPositiveButton("继续查看",null).setNeutralButton("返回首页"){_,_->finish()}.show()
    }
    private fun back() {
        if (::web.isInitialized && !failed && web.canGoBack() && Plan.host(web.url)=="libzw.csu.edu.cn") web.goBack()
        else finish()
    }
    @Deprecated("Back on Android 12 and earlier")
    override fun onBackPressed() { back() }
    override fun onResume() {
        super.onResume()
        if (::web.isInitialized) web.onResume()
        active=true
        loop.post(poll)
    }
    override fun onPause() {
        active=false
        loop.removeCallbacks(poll)
        if (::web.isInitialized) {
            web.onPause()
            CookieManager.getInstance().flush()
        }
        super.onPause()
    }
    override fun onDestroy() {
        loop.removeCallbacksAndMessages(null)
        if (::web.isInitialized) {
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }
}
