package cn.seatnote.local

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.*
import android.webkit.*

/** Only the read-only login probe is loaded here. No seat preferences or submission script. */
class LoginService : Service() {
    private val monitor by lazy { LoginMonitor(this) }
    private val handler = Handler(Looper.getMainLooper())
    private val probe by lazy {
        "(function(){\n" + assets.open("login_check.js").bufferedReader().use { it.readText() } +
            "\nreturn checkLoginPage();})()"
    }
    private var page: WebView? = null
    private var wake: PowerManager.WakeLock? = null
    private var loginSince = 0L
    private var done = false
    private var manual = false
    private var startedAt = 0L
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (startedAt != 0L) return START_NOT_STICKY
        manual = intent?.getBooleanExtra("manual",false) == true
        startedAt = System.currentTimeMillis()
        try {
            val note = Notification.Builder(this, "booking_work")
                .setSmallIcon(R.drawable.notification).setOngoing(true).setOnlyAlertOnce(true)
                .setContentTitle("正在检测学校登录状态").setContentText("只检查官网访问，不选座或提交。")
                .setVisibility(Notification.VISIBILITY_PRIVATE).build()
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(107,note,ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            else startForeground(107,note)
            wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"SeatNote:login").apply { acquire(43_000L) }
            handler.postDelayed({ unknown("官网响应超时，请稍后重试。") }, 38_000L)
            WebEngine.start(applicationContext) { ready ->
                if (!done) {
                    if (ready) startPage() else unknown("请检查系统网页组件。")
                }
            }
        } catch (_: Exception) { unknown("检测启动失败，请检查系统权限。") }
        return START_NOT_STICKY
    }

    private fun startPage() {
        try {
            val view = WebView(this)
            page = view
            WebEngine.configure(view)
            view.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                    if (!req.isForMainFrame || Plan.host(req.url.toString()) != null) return false
                    unknown("跳转超出学校站点范围，检测已停止。")
                    return true
                }
                override fun onPageStarted(v: WebView, url: String?, favicon: Bitmap?) {
                    if (Plan.host(url) == null) {
                        v.stopLoading()
                        unknown("无法核对学校网址。")
                    }
                }
                override fun onReceivedError(v: WebView, req: WebResourceRequest, error: WebResourceError) {
                    if (req.isForMainFrame) unknown("连接官网失败，请检查网络后重试。")
                }
                override fun onReceivedHttpError(v: WebView, req: WebResourceRequest, response: WebResourceResponse) {
                    if (req.isForMainFrame) unknown("官网暂时不可用，请稍后重试。")
                }
                override fun onReceivedSslError(v: WebView, handler: SslErrorHandler, error: SslError) {
                    handler.cancel()
                    unknown("网站证书检查失败。")
                }
                override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                    unknown("网页组件中断，请重新检测。")
                    return true
                }
            }
            WebEngine.mobileSize(view)
            view.loadUrl(Plan.HOME)
            handler.postDelayed(tick,650L)
        } catch (_: Exception) { unknown("无法打开学校页面。") }
    }

    private val tick = Runnable {
        if (!done) {
            try { read() } catch (_: Exception) { unknown("无法检测登录状态。") }
        }
    }
    private fun read() {
        val v = page ?: return
        if ((!manual && !monitor.enabled) || Preferences(this).running > 0L ||
            monitor.history.checkedAt > startedAt) return finish(null)
        val url = v.url
        if (Plan.host(url) == "ca.csu.edu.cn") return observe("LOGIN")
        if (Plan.host(url) != "libzw.csu.edu.cn" || url?.startsWith(Plan.HOME) != true)
            return observe("WAIT")
        v.evaluateJavascript(probe) { if (!done) observe(it.orEmpty().trim('"')) }
    }

    private fun observe(code: String) {
        if (done) return
        when (code) {
            "ACTIVE" -> return finish(LoginStatus.ACTIVE)
            "VERIFY" -> return finish(LoginStatus.VERIFY,"请在「官网查座」完成学校验证。")
            "LOGIN" -> {
                val now = SystemClock.elapsedRealtime()
                if (loginSince == 0L) loginSince = now
                if (now - loginSince >= 10_000L)
                    return finish(LoginStatus.REQUIRED,"请在「官网查座」重新登录，再检测一次。")
            }
            else -> loginSince = 0L
        }
        handler.postDelayed(tick,750L)
    }

    private fun unknown(reason: String) = finish(LoginStatus.UNKNOWN,reason)
    private fun finish(status: LoginStatus?, reason: String = "") {
        if (done) return
        done = true
        handler.removeCallbacksAndMessages(null)
        try {
            if (status != null && monitor.history.checkedAt <= startedAt && (manual || monitor.enabled))
                monitor.record(status, reason=reason, warn=true)
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onTimeout(startId: Int) { unknown("系统中断了检测。") }
    override fun onTimeout(startId: Int, fgsType: Int) { unknown("系统中断了检测。") }
    override fun onDestroy() {
        done = true
        handler.removeCallbacksAndMessages(null)
        wake?.let { if (it.isHeld) it.release() }
        runCatching { page?.destroy() }
        page = null
        LoginMonitor.running = false
        super.onDestroy()
    }
}
