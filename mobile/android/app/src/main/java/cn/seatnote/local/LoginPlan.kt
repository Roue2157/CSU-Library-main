package cn.seatnote.local

import java.time.Instant

enum class LoginStatus(val label: String) {
    NONE("尚未检测"), ACTIVE("登录有效"), REQUIRED("需要重新登录"),
    VERIFY("需要本人验证"), UNKNOWN("暂时无法确认")
}

/** Successful checks do not renew a seven-day estimate. */
data class LoginHistory(
    val status: LoginStatus = LoginStatus.NONE,
    val checkedAt: Long = 0L,
    val anchor: Long = 0L,
    val estimated: Boolean = false,
    val reminded: Boolean = false
) {
    val reminderAt get() = if (anchor <= 0 || reminded) 0L else anchor + 6 * DAY
    val projectedEnd get() = if (anchor <= 0) 0L else anchor + 7 * DAY

    fun record(result: LoginStatus, now: Long, manualLogin: Boolean = false): LoginHistory {
        if (result == LoginStatus.REQUIRED) return LoginHistory(result, now)
        if (result == LoginStatus.ACTIVE && (manualLogin || anchor == 0L))
            return LoginHistory(result, now, now, !manualLogin)
        return copy(status = result, checkedAt = now)
    }

    companion object { const val DAY = 86_400_000L }
}

object LoginPlan {
    const val NIGHT = 22 * 60
    const val LEAD = 5 * 60_000L
    fun before(now: Long, armed: Long): Long =
        if (armed - LEAD > now) armed - LEAD else 0L
    fun evening(now: Long): Long = Plan.next(Instant.ofEpochMilli(now), NIGHT).toEpochMilli()
    // A late check must yield to the real booking, even across midnight.
    fun mayCheck(now: Long, at: Long, armed: Long): Boolean =
        at > 0 && now - at in 0L..(15 * 60_000L) && (armed == 0L || armed - now > 65_000L)
    fun wakeInIdle(night: Long, armed: Long): Boolean =
        armed == 0L || kotlin.math.abs(armed-night) > 15 * 60_000L
}
