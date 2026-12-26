package cn.seatnote.local

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import java.time.Instant

class Preferences(context: Context) {
    private val data = context.getSharedPreferences("study", Context.MODE_PRIVATE)
    var seats: List<String>
        get() = Plan.parse(data.getString("seats","").orEmpty())
        set(value) { data.edit().putString("seats", value.joinToString(",")).apply() }
    var minute: Int
        get() = data.getInt("minute", Plan.DEFAULT_MINUTE)
        set(value) { data.edit().putInt("minute", value).apply() }
    var enabled: Boolean
        get() = data.getBoolean("daily", false)
        set(value) { data.edit().putBoolean("daily", value).apply() }
    var testAt: Long
        get() = data.getLong("testAt", 0L)
        set(value) { data.edit().putLong("testAt", value).apply() }
    var lastAlert: Long
        get() = data.getLong("lastAlert", 0L)
        set(value) { data.edit().putLong("lastAlert", value).apply() }
    // The v0.2 daily flag alone only authorizes reminders.
    var auto: Boolean
        get() = data.getBoolean("auto", false)
        set(value) { data.edit().putBoolean("auto", value).apply() }
    var trial: Boolean
        get() = data.getBoolean("trial", false)
        set(value) { data.edit().putBoolean("trial", value).apply() }
    var armed: Long
        get() = data.getLong("armed", 0L)
        set(value) { data.edit().putLong("armed", value).apply() }
    val lastDay get() = data.getString("lastDay", "").orEmpty()
    val running get() = data.getLong("running", 0L)
    val runTrial get() = data.getBoolean("runTrial", false)
    val runManual get() = data.getBoolean("runManual", false)
    val runMinute get() = data.getInt("runMinute", minute)
    val runSeats get() = Plan.parse(data.getString("runSeats", "").orEmpty())
    val runDay get() = data.getString("runDay", "").orEmpty()
    val pendingSeat get() = data.getString("pendingSeat", "").orEmpty()
    val lastResult get() = data.getString("result", "").orEmpty()
    val lastDetail get() = data.getString("detail", "").orEmpty()
    val resultAt get() = data.getLong("resultAt", 0L)
    val reservationCheckedAt get() = data.getLong("reservationCheckedAt", 0L)

    val resultTrial get() = data.getBoolean("resultTrial", false)
    private fun traceKey(trial: Boolean) = if (trial) "trialTrace" else "bookingTrace"
    fun trace(trial: Boolean) = data.getString(traceKey(trial), "").orEmpty()

    fun logStep(id: Long, text: String) {
        if (running != id) return
        val lines = trace(runTrial).lines()
        val seconds = ((System.currentTimeMillis() - id) / 1000).coerceAtLeast(0L)
        val recent = if (lines.size < 50) lines else listOf(lines.first(), "…") + lines.takeLast(47)
        val next = recent + "${seconds} 秒   $text"
        data.edit().putString(traceKey(runTrial), next.joinToString("\n")).apply()
    }

    fun immediateRequest(now: Instant = Instant.now()): ImmediateRequest {
        val day = Plan.tomorrow(now)
        val checkedAt = reservationCheckedAt
        val verified = ReservationStatus.checked(day, data.getString("reservationCheckedDay", null),
            data.getString("reservationCheckedStatus", null), checkedAt)
        val previous = verified ?: if (data.getString("realDay", "") == day.toString()) {
            runCatching { ReservationStatus.valueOf(data.getString("realStatus", "").orEmpty()) }
                .getOrDefault(ReservationStatus.UNCERTAIN)
        } else ReservationStatus.legacy(day.toString(), lastDay, lastResult, lastDetail, trace(false))
        return ImmediateRequest(day, seats, previous, data.getLong("realRun", 0L),
            if (trial) testAt else 0L, if (verified != null) checkedAt else 0L)
    }

    internal fun recordReservationCheck(snapshot: ImmediateRequest, result: ReservationCheck): Boolean {
        val now = Instant.now()
        val status = immediateRequest(now).refreshedStatus(snapshot, result,
            running != 0L, LoginMonitor.running) ?: return false
        val day = snapshot.day.toString()
        val edit = data.edit().putString("reservationCheckedDay", day)
            .putString("reservationCheckedStatus", status.name)
            .putLong("reservationCheckedAt", now.toEpochMilli())
        // Clearing a manual retry block must never re-arm an already skipped daily attempt.
        if (status == ReservationStatus.RESERVED) edit.putString("lastDay", day)
        return edit.commit()
    }

    fun begin(id: Long, day: String, rehearsal: Boolean, manual: Boolean): Boolean {
        require(!manual || !rehearsal)
        val source = when {
            rehearsal -> "只读演练"
            manual -> "立即预约"
            else -> "定时预约"
        }
        val edit = data.edit().putLong("running", id).putBoolean("runTrial", rehearsal)
            .putBoolean("runManual", manual).putInt("runMinute", minute)
            .putString("runSeats", seats.joinToString(","))
            .putString("runDay", day).remove("pendingSeat")
            .putString(traceKey(rehearsal), "${LoginMonitor.stamp(id)} $source  ·  目标 $day")
        if (!rehearsal && !manual) edit.putString("lastDay", day)
        return edit.commit()
    }
    fun pending(value: String) = data.edit().putString("pendingSeat", value).commit()
    fun record(outcome: Outcome, finish: Boolean, trial: Boolean) {
        val editor = data.edit().putString("result", outcome.title).putString("detail", outcome.detail)
            .putLong("resultAt", System.currentTimeMillis())
            .putBoolean("resultTrial", trial)
        if (finish) {
            if (!trial) {
                editor.putLong("realRun", running).putString("realDay", runDay)
                    .putString("realStatus", outcome.status.name)
                    .remove("reservationCheckedDay").remove("reservationCheckedStatus")
                    .remove("reservationCheckedAt")
                // A manual failure must not cancel a future scheduled attempt.
                if (outcome.status.blocksRetry) editor.putString("lastDay", runDay)
            }
            editor.remove("running").remove("pendingSeat").remove("runSeats").remove("runManual")
        } else if (running == 0L || runTrial != trial) {
            editor.remove(traceKey(trial))
        }
        editor.commit()
    }
}

class Reminders(private val context: Context) {
    private val manager = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val prefs = Preferences(context)
    private val channel = "daily_study"
    private val results = "booking_results"
    private val work = "booking_work"
    init {
        notifications.createNotificationChannels(listOf(
            NotificationChannel(channel, "自习提醒", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(results, "预约、演练和登录提醒", NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(work, "预约与检测进度", NotificationManager.IMPORTANCE_LOW)
        ))
    }
    private fun available(id: String): Boolean =
        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(
            Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannel(id)?.importance != NotificationManager.IMPORTANCE_NONE
    val canNotify get() = available(channel)
    val canReport get() = available(results)
    val exact: Boolean get() = Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()

    private fun operation(code: Int, at: Long = 0): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).putExtra("test", code == 2)
            .putExtra("watch", code == 3).putExtra("at", at)
        return PendingIntent.getBroadcast(context, code, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun schedule(at: Long, code: Int, precise: Boolean): Boolean {
        val operation = operation(code, at)
        if (exact) {
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                return true
            } catch (_: SecurityException) { /* Special access may have just changed. */ }
        }
        if (precise) {
            manager.cancel(operation)
            return false
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        return true
    }

    fun daily(): Boolean {
        if (!prefs.enabled) {
            manager.cancel(operation(1))
            prefs.armed = 0L
            LoginMonitor(context).schedule()
            return true
        }
        val next = Plan.next(Instant.now(), prefs.minute, if (prefs.auto) prefs.lastDay else "").toEpochMilli()
        // A one-off rehearsal must never take the slot of a real booking.
        if (prefs.auto && prefs.trial && prefs.testAt in (next - 120_000L)..(next + 120_000L)) {
            setTest(false)
        }
        val ok = schedule(next, 1, prefs.auto)
        prefs.armed = if (ok) next else 0L
        LoginMonitor(context).schedule()
        return ok
    }

    fun setTest(start: Boolean, trial: Boolean = false): Boolean {
        val at = System.currentTimeMillis() + 60_000L
        if (start && prefs.auto && prefs.armed in (at - 120_000L)..(at + 120_000L))
            return false
        val started = start && schedule(at, 2, trial)
        if (!started) manager.cancel(operation(2))
        prefs.trial = started && trial
        prefs.testAt = if (started) at else 0L
        return started == start
    }

    fun restore() {
        recover()
        val now = System.currentTimeMillis()
        if (prefs.auto && prefs.enabled && prefs.armed in 1L..now) {
            val day = Plan.tomorrow(Instant.ofEpochMilli(prefs.armed)).toString()
            if (day != prefs.lastDay) report(Outcome("预约失败", "$day · 已错过执行时间，未补约。"), false)
        }
        daily()
        if (prefs.testAt <= now || !schedule(prefs.testAt, 2, prefs.trial)) {
            prefs.testAt = 0L
            prefs.trial = false
        }
    }

    fun recover() {
        val id = prefs.running
        if (id == 0L) return
        val remaining = id + 135_000L - System.currentTimeMillis()
        if (remaining in 1L..135_000L) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, id + 135_000L, operation(3))
            return
        }
        val outcome = when {
            prefs.runTrial -> Outcome("演练未通过", "演练被系统中断，没有提交。")
            prefs.pendingSeat.isNotEmpty() -> Outcome.uncertain(
                "${prefs.runDay} · ${prefs.pendingSeat} 提交时中断，请先查官网记录。")
            else -> Outcome("预约失败", "${prefs.runDay} · 手机中断了本次执行。")
        }
        report(outcome, prefs.runTrial, id)
    }

    private fun openHome() = PendingIntent.getActivity(context, 93,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun foreground(trial: Boolean): Notification = Notification.Builder(context, work)
        .setSmallIcon(R.drawable.notification).setOngoing(true).setOnlyAlertOnce(true)
        .setContentTitle(if (trial) "正在演练 · 不提交" else "正在预约明天的座位")
        .setContentText("正在按优先级核对官网，可点此查看。")
        .setContentIntent(openHome()).setVisibility(Notification.VISIBILITY_PRIVATE).build()

    private fun automaticTargets(day: String): Boolean {
        val at = prefs.armed
        return prefs.auto && prefs.enabled && at > 0L && Plan.tomorrow(Instant.ofEpochMilli(at)).toString() == day
    }

    // The read-only check and the alarm receiver both run on the main thread.
    fun refreshReservation(snapshot: ImmediateRequest, result: ReservationCheck): Boolean {
        if (!prefs.recordReservationCheck(snapshot, result)) return false
        if (result == ReservationCheck.ACTIVE && automaticTargets(snapshot.day.toString())) daily()
        return true
    }

    fun report(result: Outcome, trial: Boolean, id: Long = 0L) {
        if (id != 0L && prefs.running != id) return
        if (id != 0L) prefs.logStep(id, "${result.title}  ${result.detail}")
        val skipSameDay = id != 0L && prefs.runManual && result.status.blocksRetry && automaticTargets(prefs.runDay)
        prefs.record(result, id != 0L, trial)
        if (skipSameDay) daily()
        if (id != 0L) manager.cancel(operation(3))
        if (!canReport) return
        val message = Notification.Builder(context, results)
            .setSmallIcon(R.drawable.notification).setContentTitle(result.title)
            .setContentText(result.detail).setStyle(Notification.BigTextStyle().bigText(result.detail))
            .setContentIntent(openHome()).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PRIVATE).build()
        try {
            notifications.notify(if (trial) 104 else 103, message)
            prefs.lastAlert = System.currentTimeMillis()
        } catch (_: SecurityException) { /* Result remains visible on the phone. */ }
    }

    // Called on the main thread directly from the confirmation. A one-off booking
    // never grants daily authority, and cannot be started with external Intent extras.
    fun bookNow(confirmed: ImmediateRequest): String? {
        val now = System.currentTimeMillis()
        val current = prefs.immediateRequest(Instant.ofEpochMilli(now))
        current.blocked(prefs.running != 0L, LoginMonitor.running)?.let { return it }
        if (current != confirmed) return "日期、座位或预约状态已变化，请重新确认。"
        if (!canReport) return "请先开启预约结果通知。"
        if (current.rehearsalAt > 0L) setTest(false)
        launch(now, trial = false, manual = true)
        return null
    }

    private fun launch(now: Long, trial: Boolean, manual: Boolean = false) {
        val day = Plan.tomorrow(Instant.ofEpochMilli(now)).toString()
        if (!trial && !manual && prefs.lastDay == day) return
        // The alarm already scheduled its successor. Never replace a running
        // manual attempt (or its trace) with a failure for the same target day.
        if (prefs.running != 0L && !trial && prefs.runManual && prefs.runDay == day) return
        val failure = when {
            prefs.running != 0L -> "已有任务运行，未重复执行。"
            prefs.seats.isEmpty() -> "请先添加常用座位。"
            !canReport -> "请打开预约结果通知。"
            !manual && !exact -> "请允许精确闹钟。"
            else -> null
        }
        val title = if (trial) "演练未通过" else "预约失败"
        if (failure != null) {
            report(Outcome(title, "$day · $failure"), trial)
            return
        }
        if (!prefs.begin(now, day, trial, manual)) {
            report(Outcome(title, "无法保存执行记录，已停止。"), trial, now)
            return
        }
        try {
            recover()
            context.startForegroundService(Intent(context, BookingService::class.java).putExtra("run", now))
        } catch (_: RuntimeException) {
            report(Outcome(title, "$day · 系统未能启动后台任务，请检查自启动与省电设置。"), trial, now)
        }
    }

    fun fire(test: Boolean, at: Long) {
        val now = System.currentTimeMillis()
        if (test) {
            if (prefs.testAt == 0L || now < prefs.testAt || at != prefs.testAt) return
            val trial = prefs.trial
            prefs.testAt = 0L
            prefs.trial = false
            if (trial) return launch(now, true)
        } else {
            if (!prefs.enabled || at != prefs.armed) return
            daily()
            if (prefs.auto) {
                if (Plan.validTrigger(at, now, prefs.minute)) launch(now, false)
                else report(Outcome("预约失败", "定时日期或时间已改变，未补约。"), false)
                return
            }
        }
        if (!canNotify) return
        val open = TaskStackBuilder.create(context)
            .addNextIntent(Intent(context, MainActivity::class.java))
            .addNextIntent(Intent(context, LibraryActivity::class.java))
            .getPendingIntent(91, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val message = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.notification)
            .setContentTitle(if (test) "自习助手 · 测试提醒" else "该查明天的座位了")
            .setContentText("点此打开学校官网，选座后需本人确认预约。")
            .setContentIntent(open).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE).build()
        try {
            notifications.notify(if (test) 102 else 101, message)
            prefs.lastAlert = now
        } catch (_: SecurityException) { /* Permission was revoked. */ }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminders = Reminders(context)
        if (intent.getBooleanExtra("watch", false)) reminders.recover()
        else reminders.fire(intent.getBooleanExtra("test", false), intent.getLongExtra("at", 0L))
    }
}

class RestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders(context).restore()
    }
}
