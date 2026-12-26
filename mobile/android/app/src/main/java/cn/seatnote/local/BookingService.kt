package cn.seatnote.local

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.*
import android.webkit.*
import org.json.JSONObject
import java.time.LocalDate

/** An alarm or a confirmed one-off request starts this bounded foreground task. The user's manual WebView is never driven. */
class BookingService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { Preferences(this) }
    private val alerts by lazy { Reminders(this) }
    private val script by lazy {
        listOf("seat_view.js", "seat_booking.js").joinToString("\n") { file ->
            assets.open(file).bufferedReader().use { it.readText() }
        }
    }
    private var web: WebView? = null
    private var wake: PowerManager.WakeLock? = null
    private var id = 0L
    private var trial = false
    private var manual = false
    private var verified = false
    private var minute = 0
    private var job: Booking? = null
    private var clicking = false
    private var finished = false
    private var inFlight = false
    private var waiting = ""
    private val phaseMessages = mutableSetOf<String>()
    private var seatStarted = 0L
    private var deadline = 0L
    private var phaseEnd = 0L
    private val startExpiry = Runnable { fail("系统网页组件启动超时，未提交。") }
    private val phaseExpiry = Runnable { expirePhase() }
    private val tick = Runnable {
        try { step() } catch (_: RuntimeException) { fail("读取官网页面失败。") }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (id != 0L) return START_NOT_STICKY
        id = intent?.getLongExtra("run", 0L) ?: 0L
        if (id == 0L || prefs.running != id) {
            stopSelf()
            return START_NOT_STICKY
        }
        trial = prefs.runTrial
        manual = prefs.runManual
        try {
            val notification = alerts.foreground(trial)
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(105, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            } else startForeground(105, notification)
            minute = prefs.runMinute
            job = Booking(LocalDate.parse(prefs.runDay), prefs.runSeats, trial)
            val remaining = id + 110_000L - System.currentTimeMillis()
            if (remaining !in 1L..110_000L) {
                fail("启动超时，未继续执行。")
                return START_NOT_STICKY
            }
            wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SeatNote:booking").apply {
                    setReferenceCounted(false)
                    acquire(remaining + 3000L)
                }
            deadline = SystemClock.elapsedRealtime() + remaining
            handler.postDelayed({ totalTimeout() }, remaining)
            handler.postDelayed(startExpiry, 15_000L)
            prefs.logStep(id, "启动网页组件")
            WebEngine.start(applicationContext) { ready ->
                if (!finished) {
                    handler.removeCallbacks(startExpiry)
                    if (ready) {
                        armPhase(true)
                        open()
                    } else fail("系统网页组件加载失败。")
                }
            }
        } catch (_: Exception) {
            fail("无法在后台启动，请检查系统权限。")
        }
        return START_NOT_STICKY
    }

    private fun open() {
        if (finished) return
        try {
            closePage()
            val view = WebView(this)
            web = view
            WebEngine.configure(view)
            view.webViewClient = Client()
            view.webChromeClient = object : WebChromeClient() {
                override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                    result.cancel()
                    if (web === view) fail("官网需要本人确认。")
                    return true
                }
            }
            // A mobile viewport for the official list. No activity is launched on the lock screen.
            WebEngine.mobileSize(view)
            view.loadUrl(Plan.HOME)
            handler.postDelayed(tick, 650)
        } catch (_: Exception) { fail("系统网页组件不可用。") }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame || Plan.host(request.url.toString()) != null) return false
            if (web === view) fail("网页跳转超出学校站点范围。")
            return true
        }
        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            if (web === view && Plan.host(url) == null) {
                view.stopLoading()
                fail("无法验证学校网址。")
            }
        }
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (web === view && request.isForMainFrame) fail("无法连接官网，请检查网络。")
        }
        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (web === view && request.isForMainFrame) fail("官网暂时不可用，HTTP ${response.statusCode}。")
        }
        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            if (web === view) fail("网站证书检查失败。")
        }
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (web === view) fail("网页进程中断。")
            return true
        }
    }

    // Wall time is only used to check the plan. Repeated page signals must never
    // extend a seat's time budget, even when evaluateJavascript never calls back.
    private fun armPhase(newSeat: Boolean) {
        val current = job ?: return
        handler.removeCallbacks(phaseExpiry)
        val now = SystemClock.elapsedRealtime()
        waiting = ""
        phaseMessages.clear()
        if (newSeat) {
            seatStarted = now
            prefs.logStep(id, "${current.index + 1}/${current.seats.size}  ${current.seat} · 查找座位")
        } else {
            prefs.logStep(id, when (current.command) {
                Command.SELECT -> "官网显示可选，开始点选"
                Command.CHECK -> "已点选，核对座号与时段"
                Command.OPEN -> "核对通过，准备点击立即预约"
                Command.RULE -> "已点击立即预约，等待须知或回执"
                Command.SEND -> "已核对须知中的座号与时段，准备确认"
                Command.RESULT -> "已点击确认，等待预约回执"
                else -> current.command.label
            })
        }
        val budget = current.command.timeoutMs
        val ms = if (current.beforeSubmit) minOf(budget, (seatStarted + 32_000L - now).coerceAtLeast(1L))
            else budget
        phaseEnd = now + ms
        handler.postDelayed(phaseExpiry, ms)
    }

    private fun reason(): String {
        val phase = job?.command?.label ?: "初始化"
        return when {
            inFlight -> "${phase}超时，网页未回调"
            waiting.isNotEmpty() && waiting != phase -> "${phase}超时，$waiting"
            else -> "${phase}超时"
        }
    }

    private fun totalTimeout() {
        if (!finished) fail("整轮已达 110 秒，${reason()}，已停止。")
    }

    private fun expirePhase(why: String = reason()) {
        val current = job ?: return
        if (finished || !validPlan(current)) return
        val previous = current.index
        val cmd = current.command
        current.timeout(clicking, why)
        prefs.logStep(id, "${current.seats[previous]}  $why")
        if (current.needsLogin && !clicking) LoginMonitor(this).record(LoginStatus.REQUIRED)
        advance(previous, cmd, "TIMEOUT")
    }

    private fun validPlan(current: Booking): Boolean {
        if (SystemClock.elapsedRealtime() >= deadline) {
            totalTimeout()
            return false
        }
        if (prefs.running != id || (!trial && !manual && (!prefs.auto || !prefs.enabled || prefs.minute != minute)) ||
            current.seats != prefs.seats || Plan.tomorrow() != current.day) {
            fail("计划已修改或日期已变化，停止执行。")
            return false
        }
        if (!alerts.canReport || (!manual && !alerts.exact)) {
            fail(if (manual) "预约结果通知已关闭。" else "通知或精确闹钟权限已关闭。")
            return false
        }
        return true
    }

    private fun step() {
        val current = job ?: return
        val view = web ?: return
        if (finished || inFlight || !validPlan(current)) return
        if (SystemClock.elapsedRealtime() >= phaseEnd) return expirePhase()
        val url = view.url
        if (Plan.host(url) == "ca.csu.edu.cn") return response("LOGIN")
        if (url == null || !url.startsWith(Plan.HOME) || Plan.host(url) != "libzw.csu.edu.cn")
            return response("WAIT", where = "BROWSER")
        val cmd = current.command
        if (trial && cmd != Command.SCAN) return fail("演练已停止。")
        val args = listOf(current.day.toString(), current.seat, cmd.name, current.slot)
            .joinToString(",") { JSONObject.quote(it) }
        val js = "(function(){\n$script\nreturn bookingStep($args,$trial);\n})()"
        if (current.riskyClick) {
            if (prefs.pendingSeat != current.seat && !prefs.pending(current.seat))
                return fail("无法保存本地执行记录。")
            clicking = true
        }
        inFlight = true
        view.evaluateJavascript(js) { value ->
            if (finished || view !== web) return@evaluateJavascript
            inFlight = false
            val message = runCatching { JSONObject(value) }.getOrNull()
            val code = message?.optString("code").orEmpty()
            if (message == null || code.isBlank()) {
                when {
                    clicking -> fail("${cmd.label}时网页未返回有效结果。")
                    cmd == Command.SELECT -> expirePhase("点选座位后网页未返回有效状态")
                    else -> response("WAIT", where = "SCRIPT")
                }
                return@evaluateJavascript
            }
            if (clicking) {
                val expected = if (cmd == Command.OPEN) "OPENED" else "SENT"
                if (code != expected && code !in setOf("WAIT", "CLOSED", "LOST", "RULE_WAIT",
                        "LOGIN", "VERIFY", "BLOCKED", "MISMATCH")) {
                    fail("${cmd.label}时返回了未知状态。")
                    return@evaluateJavascript
                }
                if (code != expected) prefs.pending("")
                clicking = false
            }
            response(code, message.optString("slot"), message.optInt("count"), message.optString("where"))
        }
    }

    private fun response(code: String, slot: String = "", count: Int = 0, where: String = "") {
        val current = job ?: return
        if (finished) return
        val previous = current.index
        val cmd = current.command
        val status = when (code) {
            "WAIT" -> waitLabel(where)
            "LOGIN" -> "等待登录"
            "CLOSED" -> "预约未开放"
            "RULE_WAIT" -> waitLabel("ACK")
            "NAVIGATED" -> "进入次日页面"
            "ENTERED" -> "进入目标区域"
            "LIST" -> "切换列表模式"
            "ABSENT" -> "已读 $count 个座号，未匹配"
            "AREA_MISSING" -> "已读 $count 个区域，未匹配"
            "TAKEN", "LOST" -> "该座位或区域不可约"
            "REJECTED" -> "官网明确提示该座位不可约"
            else -> ""
        }
        // A page can alternate between loading and list mode on every poll.
        // Save the first occurrence per phase so earlier candidates stay visible.
        if (status.isNotEmpty() && phaseMessages.add(status)) prefs.logStep(id, status)
        waiting = status
        current.accept(code, slot, count, where)
        current.timeoutReason?.let { prefs.logStep(id, "${current.seats[previous]}  $it") }
        if (!verified && code in setOf("ENTERED","LIST","FREE","TAKEN","ABSENT","AREA_MISSING")) {
            verified = true
            LoginMonitor(this).record(LoginStatus.ACTIVE)
        }
        if (current.outcome != null && code == "LOGIN") LoginMonitor(this).record(LoginStatus.REQUIRED)
        advance(previous, cmd, code)
    }

    private fun advance(previous: Int, cmd: Command, code: String) {
        val current = job ?: return
        current.outcome?.let { finish(it); return }
        val changed = previous != current.index
        if (changed || code == "RULE_READY") prefs.pending("")
        if (changed || cmd != current.command) armPhase(changed)
        if (changed && current.reload) {
            // Invalidate the old page before another callback can run on the main thread.
            handler.removeCallbacks(tick)
            closePage()
            inFlight = false
            handler.postDelayed({ open() }, 900)
        } else {
            val delay = when (code) {
                "TAKEN" -> 150L
                "NAVIGATED", "ENTERED", "LOGIN" -> 900L
                else -> 520L
            }
            handler.postDelayed(tick, delay)
        }
    }

    private fun fail(message: String) {
        if (finished || id == 0L) return
        val result = if (clicking) Outcome.uncertain(
            "${prefs.runDay} · ${prefs.pendingSeat} 可能已提交，请查官网。$message")
        else job?.interrupted(message) ?: Outcome(if (trial) "演练未通过" else "预约失败", message)
        finish(result)
    }

    private fun closePage() {
        val old = web ?: return
        web = null
        runCatching { old.stopLoading() }
        runCatching { old.destroy() }
    }

    private fun finish(result: Outcome) {
        if (finished) return
        finished = true
        handler.removeCallbacksAndMessages(null)
        try {
            alerts.report(result, trial, id)
        } finally {
            wake?.let { if (it.isHeld) it.release() }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onTimeout(startId: Int) { fail("系统限制了后台执行时间。") }
    override fun onTimeout(startId: Int, fgsType: Int) { fail("系统限制了后台执行时间。") }
    override fun onDestroy() {
        if (!finished && prefs.running == id) fail("后台运行被系统中断。")
        handler.removeCallbacksAndMessages(null)
        closePage()
        super.onDestroy()
    }
}
