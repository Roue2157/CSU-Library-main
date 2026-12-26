package cn.seatnote.local

import android.app.*
import android.content.*
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

class LoginMonitor(private val context: Context) {
    private val data = context.getSharedPreferences("login_checks", Context.MODE_PRIVATE)
    private val prefs = Preferences(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notices = context.getSystemService(NotificationManager::class.java)
    private val alerts by lazy { Reminders(context) }
    private val booking get() = if (prefs.enabled && prefs.auto) prefs.armed else 0L

    val enabled get() = data.getBoolean("scheduled", prefs.enabled && prefs.auto)
    val detail get() = data.getString("detail", "").orEmpty()
    val history get() = LoginHistory(
        runCatching { LoginStatus.valueOf(data.getString("state", "NONE").orEmpty()) }
            .getOrDefault(LoginStatus.NONE),
        data.getLong("checked", 0L), data.getLong("anchor", 0L),
        data.getBoolean("estimated", false), data.getBoolean("reminded", false)
    )
    fun configure(value: Boolean) {
        data.edit().putBoolean("scheduled", value).apply()
        schedule()
    }

    fun setLoginDate(at: Long) {
        if (at <= 0L || at > System.currentTimeMillis() || history.anchor == 0L) return
        data.edit().putLong("anchor",at).putBoolean("estimated",false)
            .putBoolean("reminded",false).apply()
        notices.cancel(109)
        scheduleExpiry()
    }

    fun clear() {
        data.edit().clear().putBoolean("scheduled",false).apply()
        context.stopService(Intent(context, LoginService::class.java))
        schedule()
        notices.cancel(108)
        notices.cancel(109)
    }

    fun record(status: LoginStatus, manualLogin: Boolean = false, reason: String = "",
               warn: Boolean = false) {
        val prev = history
        val saved = prev.record(status, System.currentTimeMillis(), manualLogin)
        data.edit().putString("state",status.name).putLong("checked",saved.checkedAt)
            .putLong("anchor",saved.anchor).putBoolean("estimated",saved.estimated)
            .putBoolean("reminded",saved.reminded).putString("detail",reason).apply()
        if (saved.anchor != prev.anchor) {
            notices.cancel(109)
            scheduleExpiry()
        }
        if (status == LoginStatus.ACTIVE) notices.cancel(108)
        else if (warn) notify(108, status.label, reason)
    }

    private fun intent(kind: Int, at: Long): PendingIntent {
        val alarm = Intent(context,LoginReceiver::class.java)
            .putExtra("kind", kind).putExtra("at", at)
        return PendingIntent.getBroadcast(context, kind, alarm,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun set(kind: Int, at: Long, idle: Boolean = false) {
        val operation = intent(kind, at)
        if (at <= 0L) {
            alarms.cancel(operation)
            return
        }
        if (alerts.exact) {
            try {
                // Do not consume the allow-while-idle quota five minutes before the booking.
                if (idle) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                else alarms.setExact(AlarmManager.RTC_WAKEUP, at, operation)
                return
            } catch (_: SecurityException) { /* The special access changed. */ }
        }
        if (kind == EXPIRY) alarms.set(AlarmManager.RTC_WAKEUP, at, operation)
        else alarms.cancel(operation)
    }

    fun schedule() {
        val now = System.currentTimeMillis()
        val evening = LoginPlan.evening(now)
        val checks = enabled && alerts.canReport && alerts.exact
        set(NIGHT, if (checks) evening else 0L, LoginPlan.wakeInIdle(evening, booking))
        val next = if (checks) LoginPlan.before(now,booking) else 0L
        set(BEFORE, if (kotlin.math.abs(evening-next) < 60_000L) 0L else next)
        scheduleExpiry()
    }

    private fun scheduleExpiry() {
        val due = if (enabled && alerts.canReport) history.reminderAt else 0L
        if (due > 0 && System.currentTimeMillis() >= due) {
            set(EXPIRY, 0L)
            val basis = if (history.estimated) "首次检测到登录有效" else "上次登录"
            if (notify(109, "请检查学校免登录期限",
                    "距${basis}已满 6 天。7 天免登录可能即将或已经到期，请在预约前检查。"))
                data.edit().putBoolean("reminded", true).apply()
        } else set(EXPIRY, due)
    }

    fun fire(kind: Int, at: Long) {
        if (!enabled) return
        if (kind == EXPIRY) return scheduleExpiry()
        val now = System.currentTimeMillis()
        val permitted = when (kind) {
            BEFORE -> at == booking - LoginPlan.LEAD
            NIGHT -> true
            else -> false
        }
        schedule()
        if (permitted && alerts.exact && alerts.canReport && LoginPlan.mayCheck(now, at, booking))
            checkNow(false)
    }

    fun checkNow(manual: Boolean): Boolean {
        if (running || prefs.running != 0L) return false
        running = true
        try {
            context.startForegroundService(Intent(context,LoginService::class.java)
                .putExtra("manual",manual))
            return true
        } catch (_: RuntimeException) {
            running = false
            record(LoginStatus.UNKNOWN, reason="系统阻止了登录检测，请打开应用重试。", warn=true)
            return false
        }
    }

    private fun notify(id: Int, title: String, text: String): Boolean {
        if (!alerts.canReport) return false
        val open = PendingIntent.getActivity(context, 108,
            Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val message = Notification.Builder(context, "booking_results")
            .setSmallIcon(R.drawable.notification).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open)
            .setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()
        return try {
            notices.notify(id,message)
            prefs.lastAlert = System.currentTimeMillis()
            true
        } catch (_: SecurityException) { false }
    }

    companion object {
        const val NIGHT = 11
        const val BEFORE = 12
        const val EXPIRY = 13
        var running = false
        fun stamp(value: Long): String = Instant.ofEpochMilli(value).atZone(Plan.zone)
            .format(DateTimeFormatter.ofPattern("M月d日 HH:mm",Locale.CHINA))
    }
}

class LoginReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        LoginMonitor(context).fire(intent.getIntExtra("kind",0), intent.getLongExtra("at",0L))
    }
}
