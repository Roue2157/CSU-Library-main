package cn.seatnote.local

import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.*
import java.time.LocalDate

/** A single foreground, read-only check. No alarms, notification permission or booking code. */
class ReservationProbe(
    private val context: Context,
    private val day: LocalDate,
    private val onResult: (ReservationCheck, String) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var page:WebView? = null
    private var closed = false
    private var loginSince = 0L
    private var generation = 0
    private val script by lazy {
        val source = context.assets.open("reservation_check.js").bufferedReader().use { it.readText() }
        "(function(){\n$source\nreturn checkReservationPage('$day');})()"
    }

    fun start() {
        handler.postDelayed({ fail("官网响应超时，请检查网络后重试。") }, 30_000L)
        WebEngine.start(context.applicationContext) { ready ->
            if (!closed) {
                if (ready) runCatching { open() }.onFailure { fail("无法打开学校预约页面。") }
                else fail("请检查系统 WebView 组件。")
            }
        }
    }

    private fun open() {
        val view = WebView(context)
        page = view
        WebEngine.configure(view)
        view.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        view.webViewClient = object:WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                if (!req.isForMainFrame || Plan.host(req.url.toString()) != null) return false
                fail("已停止跳转到校外网站。")
                return true
            }
            override fun onPageStarted(v:WebView, url:String?, icon:Bitmap?) {
                generation++
                if (Plan.host(url) == null) {
                    v.stopLoading()
                    fail("无法确认学校网址。")
                }
            }
            override fun onReceivedError(v:WebView, req:WebResourceRequest, err:WebResourceError) {
                if (req.isForMainFrame) fail("连接官网失败，请检查网络。")
            }
            override fun onReceivedHttpError(v:WebView, req:WebResourceRequest, response:WebResourceResponse) {
                if (req.isForMainFrame) fail("官网暂时不可用，请稍后重试。")
            }
            override fun onReceivedSslError(v:WebView, ssl:SslErrorHandler, err:SslError) {
                ssl.cancel()
                fail("学校网站证书检查失败。")
            }
            override fun onRenderProcessGone(v:WebView, detail:RenderProcessGoneDetail):Boolean {
                fail("网页组件中断，请重新刷新。")
                return true
            }
        }
        WebEngine.mobileSize(view)
        view.loadUrl(Plan.HOME)
        later()
    }

    private fun later() {
        handler.postDelayed({
            if (!closed) runCatching { read() }.onFailure { fail("无法读取官网预约记录。") }
        }, 500L)
    }

    private fun read() {
        val view = page ?: return
        val url = view.url
        if (Plan.host(url) == "ca.csu.edu.cn") return observe("LOGIN")
        if (Plan.host(url) != "libzw.csu.edu.cn" || url?.startsWith(Plan.HOME) != true) return later()
        val version = generation
        view.evaluateJavascript(script) { value ->
            if (!closed) {
                if (version != generation || view.url != url) later()
                else observe(value.orEmpty().trim('"'))
            }
        }
    }

    private fun observe(code:String) {
        if (code != "LOGIN") loginSince = 0
        when(code) {
            "ACTIVE" -> finish(ReservationCheck.ACTIVE)
            "EMPTY" -> finish(ReservationCheck.EMPTY)
            "WAIT" -> later()
            "LOGIN" -> {
                val now = SystemClock.elapsedRealtime()
                if (loginSince == 0L) loginSince = now
                // A valid CAS session can redirect back without user interaction.
                if (now-loginSince < 7000L) later()
                else finish(ReservationCheck.LOGIN,"请在「官网查座」登录后再刷新。")
            }
            "VERIFY" -> finish(ReservationCheck.VERIFY,"请在「官网查座」完成人工验证后再刷新。")
            else -> fail("官网未返回可核实的完整预约列表，请到官网查看当前预约后重试。")
        }
    }

    private fun fail(message:String) = finish(ReservationCheck.UNKNOWN,message)

    private fun finish(result:ReservationCheck, reason:String = "") {
        if (closed) return
        cancel()
        onResult(result, reason)
    }

    fun cancel() {
        if (closed) return
        closed = true
        handler.removeCallbacksAndMessages(null)
        val old = page
        page = null
        // Destroy after returning from WebView callbacks, including renderer failure.
        if (old != null) handler.post { runCatching { old.destroy() } }
    }
}
