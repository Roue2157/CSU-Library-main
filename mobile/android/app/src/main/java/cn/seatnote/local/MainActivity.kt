package cn.seatnote.local

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.*
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : Activity() {
    private companion object { const val BOOK_NOW = 6 }
    private val prefs by lazy { Preferences(this) }
    private val monitor by lazy { LoginMonitor(this) }
    private val alerts by lazy { Reminders(this) }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var page: LinearLayout
    private val timer = Runnable { render() }
    private var probe: ReservationProbe? = null
    private var permissionAction = 0
    private var waitingForExact = 0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        permissionAction = state?.getInt("permissionAction") ?: 0
        waitingForExact = state?.getInt("waitingForExact") ?: 0
        page = column()
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isSmoothScrollingEnabled = android.animation.ValueAnimator.areAnimatorsEnabled()
            val limit=dp(1440)
            val pageWidth=if(resources.configuration.screenWidthDp > 1440) limit else MATCH
            addView(page, FrameLayout.LayoutParams(pageWidth, WRAP, Gravity.CENTER_HORIZONTAL))
        }
        content(scroll)
        // Do not stall a later tap on “官网查座” while loading the WebView provider.
        scroll.post { WebEngine.start(applicationContext) }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("permissionAction", permissionAction)
        outState.putInt("waitingForExact", waitingForExact)
        super.onSaveInstanceState(outState)
    }
    override fun onResume() {
        super.onResume()
        // Recreate alarms after a force stop. Leave an already-due broadcast time to arrive.
        val now = System.currentTimeMillis()
        if (now - prefs.armed !in 0L..60_000L && now - prefs.testAt !in 0L..60_000L) {
            alerts.restore()
        } else alerts.recover()
        render()
        if (waitingForExact != 0) {
            val action = waitingForExact
            waitingForExact = 0
            if (alerts.exact && alerts.canReport) enable(action)
            else toast("未授权精确闹钟或通知，任务未开启")
        }
    }
    override fun onPause() {
        handler.removeCallbacks(timer)
        stopRefresh()
        super.onPause()
    }

    private val grid by lazy { Grid(this) }
    // Remember the last rendered state only. Rebuilding the screen must not replay feedback.
    private var lastAuto: Boolean? = null
    private var lastMonitor: Boolean? = null
    private var lastRun: Long? = null
    private var lastRefresh: Long? = null

    private fun render() {
        if (isFinishing || isDestroyed) return
        val request = prefs.immediateRequest()
        val running = prefs.running != 0L
        val pending = prefs.testAt > 0 && System.currentTimeMillis() < prefs.testAt + 60 * 60_000L
        val key = page.findFocus()?.let { if (!it.isInTouchMode) it.contentDescription?.toString() else null }
        page.removeAllViews()

        val header = row().apply { pad(grid.gutter,8,grid.gutter-8,8) }
        val bookSize=if (grid.stack) 32 else 40
        header.put(glyph(Symbol.BOOK,PAPER,22).apply {setBackgroundColor(INK)},bookSize,bookSize)
        header.put(label("自习助手",if(grid.compact || grid.large) 18 else 24,INK,true),0,WRAP,1f,left=8)
        header.put(link("官网查座",if(grid.stack || grid.compact) null else Symbol.LINK) { openLibrary() },WRAP)
        header.put(iconButton(Symbol.GEAR,"设置与帮助"){settings()},48,48,left=4)
        page.put(header)
        page.rule()
        val title = when {
            running -> if (prefs.runTrial) "演练中" else "预约中"
            probe != null -> "刷新中"
            request.previous == ReservationStatus.RESERVED -> "已有预约"
            request.previous == ReservationStatus.UNCERTAIN -> "待核实"
            else -> "立即预约"
        }
        val icon = when(request.previous) {
            ReservationStatus.RESERVED -> Symbol.CHECK
            ReservationStatus.UNCERTAIN -> Symbol.INFO
            else -> Symbol.PLANE
        }
        val feedback = when {
            running && prefs.runManual && lastRun==0L -> Feedback.SENDING
            running || probe!=null -> Feedback.BUSY
            else -> Feedback.IDLE
        }
        val poster = BookingPoster(this,request.day,title,icon,feedback,
            reservationControl(request,running)) { prepareNow() }
        lastRun=prefs.running
        lastRefresh=request.checkedAt
        val schedule = planPanel(running,pending)
        if (grid.split) {
            val pair = row().apply {
                put(poster,0,WRAP,1f)
                put(schedule,0,WRAP,1f,left=grid.gap)
            }
            page.put(pair,top=grid.section)
        } else {
            page.put(poster)
            page.put(schedule)
        }

        if (running || pending || prefs.lastResult.isNotEmpty()) page.put(activityPanel(running,pending,request.checkedAt>0L))
        if (grid.split) {
            val panels = row().apply {
                gravity=Gravity.TOP
                put(loginCard(),0,WRAP,1f)
                put(seatPanel(request.seats),0,WRAP,1f,left=grid.gap)
            }
            page.put(panels,top=grid.section)
        } else {
            page.put(loginCard())
            page.rule()
            page.put(seatPanel(request.seats))
        }
        if (!key.isNullOrEmpty()) {
            val controls=ArrayList<View>()
            page.addFocusables(controls,View.FOCUS_FORWARD)
            controls.firstOrNull { it.contentDescription?.toString()==key }?.requestFocus()
        }
        handler.removeCallbacks(timer)
        val now = Instant.now()
        val next = minOf(Plan.next(now,0).toEpochMilli(),Plan.next(now,prefs.minute).toEpochMilli())
        handler.postDelayed(timer,if (LoginMonitor.running) 1000L else if (running || pending) 3000L
            else (next-System.currentTimeMillis()+1500L).coerceAtLeast(1500))
    }

    private fun planPanel(running:Boolean,pending:Boolean): LinearLayout {
        val automatic = prefs.enabled && prefs.auto
        val reminder = prefs.enabled && !prefs.auto
        val panel=column().apply { setBackgroundColor(INK); pad(grid.inset,16,grid.inset,8) }
        val top=row()
        top.put(label("每日自动预约",24,PAPER),0,WRAP,1f)
        top.put(InkSwitch(this,true,automatic,lastAuto).apply {
            contentDescription="每日自动预约"
            setOnClickListener {
                if (isChecked) {
                    isChecked=false
                    prepare(3)
                } else disableDaily()
            }
        },72,48,left=8)
        lastAuto=automatic
        panel.put(top)
        val whenText=Plan.hhmm(prefs.minute)
        val clock=row().apply {
            contentDescription="修改每天的执行时间，当前北京时间 $whenText"
            tap(true){changeTime()}
        }
        clock.put(PosterDigits(this,whenText,80,PAPER,.92f,-.035f),0,WRAP,1f)
        val zone=column().apply { gravity=Gravity.END }
        zone.put(glyph(Symbol.PENCIL,PAPER,20),24,24)
        zone.put(label("北京时间",14,PAPER),WRAP,top=4)
        clock.put(zone,WRAP,left=16)
        panel.put(clock,top=8)
        val nextAt = Instant.ofEpochMilli(prefs.armed).atZone(Plan.zone)
        val dateFormat = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)
        val missingNotifications = (automatic && !alerts.canReport) || (reminder && !alerts.canNotify)
        val missingAlarm = automatic && !alerts.exact
        val sub = when {
            missingNotifications -> "通知已关闭，点此打开通知设置"
            missingAlarm -> "自动预约已暂停，点此授权精确闹钟"
            automatic && prefs.armed > 0 ->
                "下次 ${nextAt.format(dateFormat)}执行  →  预约${nextAt.plusDays(1).format(dateFormat)}"
            reminder -> "当前仅提醒，预约需本人操作"
            else -> "开启后按优先级预约明天的座位，成功即停止"
        }
        val dark = !grid.short
        val notes = if (dark) panel else column().apply {pad(grid.inset,0,grid.inset,8)}
        val textInk = if (dark) PAPER else INK
        notes.put(label(sub,14,if(dark && (missingNotifications || missingAlarm)) YELLOW else textInk).apply {
            if(missingNotifications || missingAlarm) {
                minimumHeight = dp(48)
                gravity=Gravity.CENTER_VERTICAL
                contentDescription=sub
                tap(dark){if(missingNotifications) notificationSettings() else exactSettings()}
            }
        },top=16)
        notes.rule(16,textInk,1)
        val left = when {
            automatic && alerts.exact -> label("精确闹钟已允许",14,textInk).apply {gravity=Gravity.CENTER_VERTICAL}
            automatic -> link("允许精确闹钟",dark=dark) { exactSettings() }
            reminder -> link("关闭每日提醒",dark=dark) { disableDaily() }
            else -> link("只开启提醒",Symbol.BELL,dark=dark) { requireNotifications(1) }
        }
        val testTitle=when {
            pending -> if (prefs.trial) "取消演练" else "取消测试"
            running -> "正在执行"
            else -> "1 分钟后演练"
        }
        val test=if(running && !pending) label(testTitle,14,textInk) else
            link(testTitle,if(pending) Symbol.CLOSE else Symbol.PLAY,dark) {
                if (pending) {
                    alerts.setTest(false)
                    render()
                } else prepare(4)
            }
        val footer=if (grid.stack) column() else row()
        footer.minimumHeight=dp(48)
        if (grid.stack) {
            footer.put(left)
            footer.put(test)
        } else {
            footer.put(left,0,WRAP,1f)
            footer.put(test,0,WRAP,1f,left=12)
        }
        notes.put(footer,top=8)
        return if(dark) panel else column().apply {
            put(panel)
            put(notes)
            rule()
        }
    }

    private fun activityPanel(running:Boolean,pending:Boolean,refreshed:Boolean): LinearLayout {
        val trial = if(running) prefs.runTrial else prefs.resultTrial
        val title = when {
            running -> if(trial) "正在演练 · 未提交" else "正在预约"
            pending -> if (prefs.trial) "已安排锁屏演练" else "已安排测试提醒"
            refreshed && !trial -> "上次执行 · ${prefs.lastResult}"
            else -> prefs.lastResult
        }
        val stamp = when {
            running -> prefs.runDay
            pending -> LoginMonitor.stamp(prefs.testAt)
            else -> LoginMonitor.stamp(prefs.resultAt)
        }
        val detail = when {
            running -> prefs.trace(trial).substringAfterLast('\n').ifBlank { "正在核对官网，请稍候。" }
            pending -> "可锁屏等待通知，本次测试不会提交预约。"
            else -> prefs.lastDetail
        }
        val warn=title.contains("失败") || title.contains("未通过") || title.contains("待核实")
        val history=column().apply {pad(grid.inset,24,grid.inset,16)}
        val date=row()
        date.put(View(this).apply{setBackgroundColor(if(warn) RED else BLUE)},16,16)
        date.put(label(stamp),0,WRAP,1f,left=8)
        history.put(date)
        history.put(label(title,24).apply{accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE},top=8)
        history.put(label(detail,14),top=8)
        if (!pending && prefs.trace(trial).isNotEmpty()) {
            history.put(link("查看执行记录",Symbol.ARROW){showTrace(trial)},WRAP,top=8)
        }
        return column().apply { put(history); rule() }
    }

    private fun loginCard(): LinearLayout {
        val state = monitor.history
        val busy = LoginMonitor.running
        val card = column().apply {pad(grid.inset,24,grid.inset,24)}
        val first = if(grid.stack) column() else row()
        val title = if (busy) "检测登录中…" else state.status.label
        val warn = state.status in setOf(LoginStatus.REQUIRED,LoginStatus.VERIFY)
        val info = column()
        val caption=row()
        caption.put(View(this).apply{setBackgroundColor(if(warn) RED else BLUE)},16,16)
        caption.put(label("学校登录",14,tracked=true),WRAP,left=8)
        info.put(caption)
        info.put(label(title,24),top=8)
        val button=action(if(busy) "检测中" else "立即检测",Symbol.PROBE,compact=grid.compact,
            feedback=if(busy) Feedback.BUSY else Feedback.IDLE) {
            if (!monitor.checkNow(true)) toast("有任务正在运行或系统未允许检测，请稍后再试")
            render()
        }.apply {isEnabled = !busy && prefs.running==0L && probe==null; contentDescription=text}
        if(grid.stack) {
            first.put(info)
            first.put(button,WRAP,top=16)
        } else {
            first.put(info,0,WRAP,1f)
            first.put(button,WRAP,left=8)
        }
        card.put(first)
        if(state.checkedAt!=0L) card.put(label("上次检查  ${LoginMonitor.stamp(state.checkedAt)}"),top=8)
        if (!busy && monitor.detail.isNotBlank()) {
            card.put(label(monitor.detail).apply {
                if(warn) {
                    minimumHeight=dp(48)
                    contentDescription=text
                    tap { openLibrary() }
                }
            },top=8)
        }
        card.rule(24,INK,1)
        val line = row()
        line.put(label("定时检测和到期提醒",18),0,WRAP,1f)
        line.put(InkSwitch(this,false,monitor.enabled,lastMonitor).apply {
            contentDescription = "定时检测和到期提醒"
            setOnClickListener {
                if (isChecked) {
                    isChecked=false
                    requireNotifications(5)
                } else {
                    monitor.configure(false)
                    render()
                }
            }
        },72,48,left=8)
        lastMonitor=monitor.enabled
        card.put(line,top=8)
        val schedule = when {
            !monitor.enabled -> "开启后每晚检查，登录满 6 天时提醒"
            !alerts.canReport -> "请点此允许登录提醒通知"
            !alerts.exact -> "请点此允许精确闹钟，恢复定时检测"
            prefs.enabled && prefs.auto -> {
                val before = Plan.hhmm((prefs.minute + 1440 - 5) % 1440)
                "每天 22:00 和预约前 5 分钟（$before）检测"
            }
            else -> "每天 22:00 检测，登录失效时通知"
        }
        card.put(label(schedule).apply {
            if (monitor.enabled && (!alerts.canReport || !alerts.exact)) {
                minimumHeight=dp(48)
                contentDescription=text
                tap { if(!alerts.canReport) notificationSettings() else exactSettings() }
            }
        },top=8)
        if (state.anchor != 0L && monitor.enabled) {
            val basis = if (state.estimated) "按首次检测估算" else "按登录日估算"
            val note = if (state.reminded) "已提醒，请核对免登录期限"
                else "${LoginMonitor.stamp(state.reminderAt)} 提醒"
            card.put(label("$basis · $note").apply {
                pad(0,8)
                minimumHeight=dp(48)
                gravity=Gravity.CENTER_VERTICAL
                paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                contentDescription=text
                tap { changeLoginDate() }
            },top=8)
        } else if (monitor.enabled && !warn) {
            card.put(label("登录成功后估算第 6 天的提醒日期"),top=8)
        }
        return card
    }

    private fun seatPanel(seats:List<String>):LinearLayout {
        val panel=column().apply { pad(grid.inset,16,grid.inset,grid.section) }
        val heading=row()
        heading.put(label("常用座位",24),0,WRAP,1f)
        heading.put(link("添加",Symbol.PLUS){editSeats()},WRAP,left=8)
        panel.put(heading)
        if (seats.isEmpty()) {
            val empty=column().apply {
                pad(16,24)
                background=box(PAPER,INK)
                contentDescription="添加常用座位"
                tap { editSeats() }
            }
            empty.put(label("还没有常用座位",18))
            empty.put(label("先到官网查座，确定座号后点此添加。"),top=8)
            panel.put(empty,top=16)
        } else {
            val panelWidth = if(grid.split) (grid.width-grid.gap)/2 else grid.width
            val controlsWidth = if(seats.size>=3) 144 else if(seats.size==2) 96 else 48
            val stacked = grid.stack || panelWidth - grid.inset*2 - 56 - controlsWidth < 128*resources.configuration.fontScale
            seats.forEachIndexed { i,seat ->
                panel.rule(8,INK,1)
                val item=row().apply {pad(0,8)}
                val rank=(i+1).toString().padStart(2,'0')
                item.put(label(rank,if(i<99) 18 else 14,if(i==0) PAPER else INK,true).apply {
                    gravity=Gravity.CENTER
                    background=box(if (i==0) INK else PAPER,INK)
                },40,40)
                val names=column().apply {
                    contentDescription="修改 $seat"
                    pad(0,8)
                    tap {editSeats(i)}
                }
                names.put(label(seat,if(stacked || grid.split || grid.width>=420) 24 else 18))
                names.put(label("${seat[2]} 楼 ${seat[3]} 区"),top=4)
                item.put(names,0,WRAP,1f,left=16)
                val controls=row().apply {gravity=Gravity.END}
                if(i>0) controls.put(iconButton(Symbol.UP,"上移 $seat"){move(i,-1)},48,48)
                if(i<seats.lastIndex) controls.put(iconButton(Symbol.DOWN,"下移 $seat"){move(i,1)},48,48)
                controls.put(iconButton(Symbol.DELETE,"移除 $seat",20){remove(i)},48,48)
                if (!stacked) item.put(controls,WRAP)
                panel.put(item)
                if(stacked) panel.put(controls)
            }
            panel.put(label("按顺序尝试，点座号修改，用箭头调整优先级。"),top=16)
        }
        panel.put(label("演练只查座，不提交预约。"),top=8)
        return panel
    }

    private fun changeLoginDate() {
        val history = monitor.history
        if (history.anchor == 0L) return
        val from = Instant.ofEpochMilli(history.anchor).atZone(Plan.zone)
        val picker = DatePickerDialog(this,R.style.PosterDialog,{_,year,month,day ->
            val date = LocalDate.of(year,month+1,day)
            if (date <= LocalDate.now(Plan.zone)) {
                monitor.setLoginDate(date.atStartOfDay(Plan.zone).toInstant().toEpochMilli())
                render()
                toast("已更新提醒日期，不改变官网登录期限")
            }
        },from.year,from.monthValue-1,from.dayOfMonth)
        picker.setTitle("选择上次在本应用登录的日期")
        picker.datePicker.maxDate = System.currentTimeMillis()
        picker.show()
    }

    private fun disableDaily() {
        prefs.enabled = false
        prefs.auto = false
        alerts.daily()
        render()
        toast("已关闭每日任务，已提交的预约不受影响")
    }

    private fun openLibrary() {
        startActivity(Intent(this, LibraryActivity::class.java))
    }

    private fun reservationControl(request:ImmediateRequest,running:Boolean): View {
        val panel = column()
        val line = when {
            probe!=null -> link("停止刷新",Symbol.CLOSE) { stopRefresh(); render() }
            running || LoginMonitor.running -> label("任务结束后可刷新").apply {
                minimumHeight=dp(48)
                gravity=Gravity.CENTER
            }
            else -> {
                val done = lastRefresh!=null && request.checkedAt>0L && lastRefresh!=request.checkedAt
                link("刷新预约状态",Symbol.REFRESH,compact=grid.stack || grid.large,
                    feedback=if(done) Feedback.REFRESHED else Feedback.IDLE) { refreshReservation() }
            }
        }
        panel.put(line)
        if (request.checkedAt > 0L && probe==null && !running) {
            val at = Instant.ofEpochMilli(request.checkedAt).atZone(Plan.zone)
                .format(DateTimeFormatter.ofPattern("HH:mm",Locale.CHINA))
            val text = if (request.previous == ReservationStatus.CLEARED) "明天暂无预约" else "明天已有预约"
            val summary = if (grid.stack) "$at\n$text" else "$at · $text"
            panel.put(label(summary).apply {
                gravity=Gravity.CENTER
                accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
            },top=8)
        }
        return panel
    }

    private fun stopRefresh() {
        probe?.cancel()
        probe=null
    }

    private fun refreshReservation() {
        if (probe!=null) return
        if (prefs.running!=0L || LoginMonitor.running) {
            toast("请等当前任务结束后再刷新")
            return
        }
        val snapshot=prefs.immediateRequest()
        val job=ReservationProbe(this,snapshot.day) { result,reason ->
            probe=null
            val saved=alerts.refreshReservation(snapshot,result)
            render()
            if (saved) {
                toast(if (result==ReservationCheck.EMPTY) "明天没有有效预约，可点「立即预约」"
                    else "明天仍有预约，请在官网核对")
            } else {
                val detail=reason.ifEmpty { "日期、座位或任务状态已变化，请重新刷新。" }
                PosterDialog(this).setTitle("未能刷新预约状态")
                    .setMessage("$detail\n\n本次未更改预约状态，也没有提交或取消预约。")
                    .setPositiveButton("重试"){_,_->refreshReservation()}
                    .setNeutralButton("官网查座"){_,_->openLibrary()}
                    .setNegativeButton("关闭",null).show()
            }
        }
        probe=job
        render()
        job.start()
    }

    private fun prepareNow() {
        if (probe!=null) return
        val request = prefs.immediateRequest()
        if (request.seats.isEmpty()) {
            toast("请先添加常用座位")
            editSeats()
            return
        }
        if (request.previous.blocksRetry) {
            showNowDialog()
            return
        }
        requireNotifications(BOOK_NOW)
    }

    private fun showNowDialog() {
        val request = prefs.immediateRequest()
        val reason = request.blocked(prefs.running != 0L, LoginMonitor.running)
        if (reason != null) {
            if (request.previous.blocksRetry) {
                PosterDialog(this).setTitle("请核对官网预约记录")
                    .setMessage("$reason\n\n已在官网取消？刷新后可重新核对明天的预约。刷新本身不会提交或取消预约。")
                    .setNegativeButton("关闭",null)
                    .setNeutralButton("官网查座"){_,_-> openLibrary() }
                    .setActionIcon(Symbol.REFRESH).setPositiveButton("刷新预约状态"){_,_->refreshReservation()}.show()
            } else toast(reason)
            return
        }
        val date = request.day.format(DateTimeFormatter.ofPattern("yyyy年M月d日 E", Locale.CHINA))
        val message = buildString {
            append("明天  ·  $date\n潇湘校区馆  ·  官网勾选的时段\n\n")
            append(request.seats.joinToString(" → "))
            append("\n\n确认后用当前账号依次尝试，代你确认学校预约须知并真实提交，成功即停止。")
            if (request.previous == ReservationStatus.CLEARED) {
                append("\n\n上次刷新时，官网没有明天的有效预约。请确认此后未另行预约。")
            } else if (request.previous == ReservationStatus.FAILED) {
                append("\n\n该日上次预约失败，请先确认官网没有预约记录。")
            } else if (request.previous == ReservationStatus.LEGACY) {
                append("\n\n旧版已尝试过该日期，结果记录不完整。请先在官网核实没有预约，再确认提交。")
            }
            if (request.rehearsalAt > 0L) append("\n本次将取消待执行的演练。")
            if (prefs.auto && prefs.enabled && prefs.armed > 0L &&
                Plan.tomorrow(Instant.ofEpochMilli(prefs.armed)) == request.day) {
                append("\n\n若成功或结果待核实，自动预约会跳过同一天。")
            } else {
                append("\n\n仅执行一次，保留每日设置。")
            }
        }
        val confirm = if (request.previous == ReservationStatus.LEGACY) "已核实，确认预约" else "确认预约"
        PosterDialog(this).setTitle("立即预约明天的座位？")
            .setMessage(message).setNegativeButton("取消",null)
            .setNeutralButton("官网查座"){_,_-> openLibrary() }
            .setActionIcon(Symbol.PLANE).setPositiveButton(confirm){_,_->
                alerts.bookNow(request)?.let { toast(it) }
                render()
            }.show()
    }

    private fun prepare(action: Int) {
        if (prefs.seats.isEmpty()) {
            toast("请先添加常用座位")
            editSeats()
            return
        }
        if (action == 4) {
            PosterDialog(this).setTitle("演练一次锁屏预约？")
                .setMessage("1 分钟后用这台手机检查登录状态和次日座位，按列表顺序找到可选座位后发通知。演练不会选中座位或提交预约，也不影响每日任务。")
                .setNegativeButton("取消",null)
                .setActionIcon(Symbol.PLAY).setPositiveButton("开始演练"){_,_-> requireNotifications(action) }.show()
            return
        }
        val whenText = Plan.hhmm(prefs.minute)
        val order = prefs.seats.take(4).joinToString(" → ") + if (prefs.seats.size>4) " 等" else ""
        PosterDialog(this).setTitle("授权每日自动预约？")
            .setMessage("每天北京时间 $whenText，用应用内登录的账号预约潇湘校区馆次日官网勾选的时段。按以下顺序尝试，预约成功后停止。\n\n$order\n\n请先阅读并遵守学校预约须知。开启后，助手会代你点击「立即预约」和须知确认，发起真实预约。请按时到馆，取消需本人操作。登录失效时需重新登录。\n\n原有的每日提醒将切换为预约结果通知。")
            .setNegativeButton("取消",null)
            .setNeutralButton("查看馆规"){_,_-> systemPage(Intent(Intent.ACTION_VIEW,
                Uri.parse("https://lib.csu.edu.cn/xxzc/kjyss/zwyy.htm"))) }
            .setPositiveButton("已阅读并授权"){_,_-> requireNotifications(action) }.show()
    }

    private fun changeTime() {
        TimePickerDialog(this,R.style.PosterDialog, { _, hour, minute ->
            prefs.minute = hour*60+minute
            alerts.daily()
            render()
            toast(if (prefs.enabled) "每日执行时间已更新" else "时间已保存")
        }, prefs.minute / 60, prefs.minute % 60,true).apply {
            setTitle("执行时间 · 北京时间")
            show()
        }
    }

    private fun editSeats(index: Int? = null) {
        val field = EditText(this).apply {
            type(18)
            setHintTextColor(INK)
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused),box(PAPER,BLUE))
                addState(intArrayOf(),box(PAPER,INK))
            }
            pad(16,16)
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            hint=if(index==null)"输入一个或多个座号" else "输入座号"
            imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            maxLines=5
            filters=arrayOf(InputFilter.LengthFilter(512))
            if(index!=null) {setText(prefs.seats[index]); selectAll()}
        }
        val inner = column()
        inner.put(label(if(index==null)"格式如 XF3A056。多个座号用空格、逗号或换行分隔，重复座号只保留一次。" else "例如 XF3A056，限一个座号。",14,INK))
        inner.put(field,top=16)
        val dialog = PosterDialog(this).setTitle(if(index==null)"添加常用座位" else "修改座号")
            .setView(inner).setNegativeButton("取消",null).setActionIcon(Symbol.CHECK).setPositiveButton("保存",null).create()
        dialog.setOnShowListener {
            dialog.positive.setOnClickListener {
                val input = runCatching {Plan.parse(field.text.toString())}.getOrNull()
                val current=prefs.seats.toMutableList()
                when {
                    input.isNullOrEmpty() -> field.error="请输入有效的潇湘校区座号，如 XF3A056"
                    index!=null && input.size!=1 -> field.error="请填写一个座号"
                    index!=null && current.any { it==input.first() && it!=current[index] } -> field.error="该座号已添加"
                    index==null && current.containsAll(input) -> field.error="这些座号已在列表中"
                    else -> {
                        if(index==null) current.addAll(input) else current[index]=input.first()
                        prefs.seats=current.distinct()
                        dialog.dismiss()
                        render()
                    }
                }
            }
        }
        dialog.show()
        field.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    private fun move(i:Int,d:Int) {
        val list = prefs.seats.toMutableList()
        list.add(i+d,list.removeAt(i))
        prefs.seats=list
        render()
    }
    private fun remove(i:Int) {
        val list=prefs.seats.toMutableList()
        PosterDialog(this).setTitle("移除 ${list[i]}？").setMessage("仅从本机常用列表移除，不影响已有预约。")
            .setNegativeButton("取消",null).setActionIcon(Symbol.DELETE).setPositiveButton("移除"){_,_->
                list.removeAt(i)
                prefs.seats=list
                if (list.isEmpty()) {
                    if(prefs.trial) alerts.setTest(false)
                    if(prefs.auto) disableDaily()
                }
                render()
            }.show()
    }

    private fun allowed(action: Int) = if (action >= 3) alerts.canReport else alerts.canNotify

    private fun requireNotifications(action: Int) {
        if (Build.VERSION.SDK_INT>=33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
            permissionAction=action
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 21)
        } else if (!allowed(action)) notificationSettings()
        else enable(action)
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,results:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,results)
        if(requestCode==21) {
            val action=permissionAction
            permissionAction=0
            if (allowed(action) && action!=0) enable(action)
            else {
                render()
                PosterDialog(this).setTitle("未开启通知")
                    .setMessage("需要通知权限才能在锁屏时看到提醒，查座不受影响。")
                    .setNegativeButton("稍后",null).setPositiveButton("通知设置"){_,_->notificationSettings()}.show()
            }
        }
    }
    private fun enable(action:Int) {
        // The confirmation is shown after notification permission, so granting
        // permission alone can never submit a request or reuse a stale date.
        if (action == BOOK_NOW) return showNowDialog()
        if (action >= 3 && !alerts.exact) {
            PosterDialog(this).setTitle("需要精确闹钟权限")
                .setMessage("允许「闹钟和提醒」后，手机才能在锁屏时按计划启动任务。授权后返回应用继续。")
                .setNegativeButton("取消",null)
                .setPositiveButton("去设置"){_,_->
                    waitingForExact=action
                    exactSettings()
                }.show()
            return
        }
        when (action) {
            1, 3 -> {
                prefs.auto = action == 3
                prefs.enabled = true
                if (!alerts.daily()) {
                    disableDaily()
                    toast("定时失败，请检查精确闹钟权限")
                } else {
                    val mode = if (prefs.auto) "自动预约" else "提醒"
                    toast("已开启每日 ${Plan.hhmm(prefs.minute)} $mode")
                }
            }
            2 -> toast(if (alerts.setTest(true)) "已安排测试提醒" else "即将执行自动预约，请稍后测试")
            5 -> {
                monitor.configure(true)
                if (monitor.history.checkedAt == 0L) monitor.checkNow(true)
                toast("已开启定时检测和到期提醒")
            }
            4 -> toast(if (alerts.setTest(true,true)) "演练将在 1 分钟后开始"
                else "时间与自动预约冲突或闹钟不可用，请稍后再试")
        }
        render()
    }
    private fun systemPage(intent:Intent) {
        runCatching {startActivity(intent)}.onFailure {toast("请在系统设置中找到自习助手")}
    }
    private fun notificationSettings() = systemPage(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
    private fun exactSettings() {
        if(Build.VERSION.SDK_INT>=31)
            systemPage(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))
    }
    private fun showTrace(trial: Boolean) {
        val body = label(prefs.trace(trial),14,INK).apply {
            setTextIsSelectable(true)
            setLineSpacing(dp(5).toFloat(), 1.0f)
            pad(0,8)
        }
        PosterDialog(this).setTitle(if (trial) "最近一次演练记录" else "最近一次预约记录")
            .setView(body)
            .setPositiveButton("关闭",null).show()
    }

    private fun settings() {
        val items=column()
        val last=if(prefs.lastAlert>0) Instant.ofEpochMilli(prefs.lastAlert).atZone(Plan.zone)
            .format(DateTimeFormatter.ofPattern("M月d日 HH:mm",Locale.CHINA)) else "暂无记录"
        items.put(label("最近发送通知  ·  $last",14,INK,true))
        items.put(label("若锁屏收不到通知，请检查通知、闹钟和后台自启动权限。小米手机可在应用管理中检查省电策略。",14,INK),top=16)
        if (prefs.trace(false).isNotEmpty())
            items.put(link("最近一次预约记录",Symbol.CLOCK){ showTrace(false) },top=16)
        if (prefs.trace(true).isNotEmpty())
            items.put(link("最近一次演练记录",Symbol.CLOCK){ showTrace(true) },top=8)
        items.put(link("1 分钟后仅测试通知",Symbol.PLAY){requireNotifications(2)},top=16)
        items.put(label("若勾选学校的 7 天免登录，助手在第 6 天提醒。升级后无法获知原登录日，可点首页的预计提醒时间校准。日常检测不会延长学校登录期限。",14,INK),top=16)
        items.put(link("通知设置",Symbol.BELL){notificationSettings()},top=16)
        if(Build.VERSION.SDK_INT>=31) items.put(link(if(alerts.exact)"精确提醒已允许" else "允许精确提醒",Symbol.CLOCK){ exactSettings() },top=8)
        items.put(link("系统应用设置",Symbol.GEAR){systemPage(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName")))},top=8)
        items.put(label("座号与时间仅存在这台手机。登录由学校网站处理，有效期由校方决定。自动预约使用官网已有登录状态。提交结果不明时请先查官网记录。",14,INK),top=16)
        val box=PosterDialog(this).setTitle("设置与帮助").setView(items)
            .setPositiveButton("完成",null).create()
        items.put(link("清除本机网页登录数据",Symbol.DELETE){ box.dismiss();clearLogin() },top=16)
        items.put(label("自习助手 0.8.0 · 个人工具，非校方应用",14,INK),top=16)
        box.show()
    }
    private fun clearLogin() {
        PosterDialog(this).setTitle("清除网页登录数据？")
            .setMessage("下次需重新登录。将关闭自动预约、演练和登录提醒，保留座号和时间。")
            .setNegativeButton("取消",null)
            .setPositiveButton("清除") {_,_->
                if (prefs.auto) disableDaily()
                if (prefs.trial) alerts.setTest(false)
                stopRefresh()
                monitor.clear()
                WebStorage.getInstance().deleteAllData()
                WebView(this).apply {clearCache(true);clearFormData();destroy()}
                CookieManager.getInstance().removeAllCookies {
                    CookieManager.getInstance().flush()
                    render()
                    toast("已清除本应用的网页数据")
                }
            }.show()
    }
}
