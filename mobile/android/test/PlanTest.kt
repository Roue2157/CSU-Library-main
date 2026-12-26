import cn.seatnote.local.*
import java.time.Instant

fun main() {
    fun scheduled(s: String, at: Int = Plan.DEFAULT_MINUTE) = Plan.next(Instant.parse(s), at).toString()
    check(Plan.hhmm(Plan.DEFAULT_MINUTE) == "06:30")
    check(scheduled("2026-12-23T22:29:59Z") == "2026-12-23T22:30:00Z")
    check(scheduled("2026-12-23T22:30:00Z") == "2026-12-24T22:30:00Z")
    check(scheduled("2026-12-31T15:59:00Z", 0) == "2026-12-31T16:00:00Z")
    check(scheduled("2026-12-31T22:00:00Z", 7*60+10) == "2026-12-31T23:10:00Z")
    check(Plan.parse(" \n,").isEmpty())
    check(Plan.parse(" xf5g010，XF3A056 \n xf5g010； XF1Z001") ==
        listOf("XF5G010", "XF3A056", "XF1Z001"))
    listOf("XF3A5", "XF8F123", "XF3A0567", "x", "XF1D999/").forEach {
        check(runCatching { Plan.parse(it) }.isFailure)
    }
    check(Plan.host(Plan.HOME) == "libzw.csu.edu.cn")
    check(Plan.host("https://ca.csu.edu.cn/authserver/login?service=abc") == "ca.csu.edu.cn")
    listOf(null, "http://libzw.csu.edu.cn/", "file:///sdcard/x", "https://ca.csu.edu.cn.evil.test/",
        "https://evil.test@ca.csu.edu.cn", "https://ca.csu.edu.cn:8080/", "javascript:void(0)").forEach {
        check(Plan.host(it) == null)
    }
    val trigger = Instant.parse("2026-12-30T22:30:00Z")
    val at = trigger.toEpochMilli()
    check(Plan.validTrigger(at, at+1200, 390))
    check(!Plan.validTrigger(at, at-1, 390))
    check(!Plan.validTrigger(at, at+86_400_000, 390))
    check(!Plan.validTrigger(at, at, 391))
    val day = Plan.tomorrow(trigger)
    check(day.toString() == "2027-01-01")
    check(Plan.next(trigger, 391, day.toString()).toString() == "2026-12-31T22:31:00Z")
    check(Plan.tomorrow(Instant.parse("2028-02-27T22:30:00Z")).toString() == "2028-02-29")
    check(!Booking.validSlot("22:00 - 07:30"))
    check(!Booking.validSlot("06:01 - 25:15"))
    val seats = listOf("XF3A057","XF3A056","XF1C002")
    val slot = "07:30 - 22:00"
    fun run(trial: Boolean = false) = Booking(day,seats,trial)
    fun Booking.submit() {
        accept("FREE",slot)
        check(command == Command.SELECT && !riskyClick)
        accept("SELECTED")
        check(command == Command.CHECK && !riskyClick)
        accept("PICK_READY")
        check(command == Command.OPEN && riskyClick)
        accept("OPENED")
        check(command == Command.RULE && !riskyClick)
        accept("RULE_WAIT")
        accept("RULE_READY")
        check(command == Command.SEND && riskyClick)
        accept("SENT")
        check(command == Command.RESULT && !riskyClick)
    }
    run().apply {
        accept("TAKEN")
        check(seat == seats[1])
        submit()
        accept("REJECTED")
        check(reload && seat == seats.last() && command == Command.SCAN)
        submit()
        accept("SUCCESS")
        check(outcome?.title == "预约成功" && outcome!!.detail.contains(seats[2]))
        accept("TAKEN")
        check(index == 2 && outcome?.title == "预约成功")
    }
    run().apply {
        repeat(8) {accept("ABSENT", count = 20)}
        accept("TAKEN")
        accept("TAKEN")
        check(outcome?.title == "预约失败")
    }
    run(true).apply {
        accept("TAKEN")
        accept("FREE",slot)
        check(command == Command.SCAN && outcome?.title == "演练通过 · 未提交")
    }
    run().apply {
        submit()
        repeat(30) { accept("WAIT") }
        check(outcome?.title == "预约结果待核实" && index == 0)
    }
    run().apply {
        submit()
        accept("EXISTING")
        check(outcome?.title == "预约失败" && index == 0)
        check(outcome!!.status == ReservationStatus.RESERVED)
    }
    listOf("VERIFY", "MISMATCH", "FAILED", "BLOCKED", "DENIED", "SUCCESS", "SENT", "???").forEach {
        run().apply {
            accept(it)
            check(outcome?.title == "预约失败" && index == 0)
        }
    }
    run().apply {
        repeat(12) {accept("LOGIN")}
        check(outcome?.detail?.contains("登录") == true)
    }
    check(Plan.parse("XF5 B002， XF5B002 ＸＦ５Ｂ００２\nXF5B003") == listOf("XF5B002", "XF5B003"))
    val one = listOf("XF5B002")
    Booking(day,one,true).apply {
        repeat(7) {accept("AREA_MISSING", count=7)}
        repeat(7) {accept("AREA_MISSING", count=29)}
        check(outcome == null)
        accept("ENTERED")
        repeat(6) {accept("ABSENT", count=21)}
        accept("FREE",slot)
        check(outcome?.title == "演练通过 · 未提交")
    }
    Booking(day,one,true).apply {
        repeat(8) {accept("AREA_MISSING",count=35)}
        check(outcome!!.detail.contains("35 个区域") && outcome!!.detail.contains("5楼B区"))
    }
    Booking(day,one,true).apply {
        repeat(8) {accept("ABSENT",count=122)}
        check(outcome!!.detail.contains("122 个座号"))
    }
    val pair = Plan.parse("XF5B002 XF5B004")
    val target = java.time.LocalDate.parse("2026-12-25")
    // The hero and one-off action use today's tomorrow, even after the daily alarm.
    val afternoon = Instant.parse("2026-12-24T07:41:00Z")
    check(Plan.tomorrow(afternoon) == target)
    check(Plan.tomorrow(Plan.next(afternoon,390)) == target.plusDays(1))
    check(Plan.tomorrow(Instant.parse("2026-12-24T15:59:59Z")) == target)
    check(Plan.tomorrow(Instant.parse("2026-12-24T16:00:00Z")) == target.plusDays(1))
    val beforeAlarm = Instant.parse("2026-12-23T22:28:00Z")
    check(Plan.tomorrow(Plan.next(beforeAlarm,390)) == target)
    check(Plan.tomorrow(Plan.next(beforeAlarm,390,target.toString())) == target.plusDays(1))

    val retry = ImmediateRequest(target, pair, ReservationStatus.FAILED, at, 0L)
    check(retry.blocked(false,false) == null)
    check(retry.blocked(true,false) != null && retry.blocked(false,true) != null)
    check(retry.copy(seats = emptyList()).blocked(false,false) != null)
    check(retry.copy(previous = ReservationStatus.NEW).blocked(false,false) == null)
    check(retry.copy(previous = ReservationStatus.RESERVED).blocked(false,false) != null)
    check(retry.copy(previous = ReservationStatus.UNCERTAIN).blocked(false,false) != null)
    check(retry != retry.copy(day = target.plusDays(1)) && retry != retry.copy(seats = pair.reversed()))
    check(retry != retry.copy(previousRun = at + 1) && retry != retry.copy(rehearsalAt = at + 1))
    fun legacy(title: String, detail: String, trace: String = "") =
        ReservationStatus.legacy(target.toString(), target.toString(), title, detail, trace)
    check(legacy("预约失败", "$target · XF5B002  执行超时。") == ReservationStatus.FAILED)
    check(legacy("预约结果待核实", "$target · XF5B002") == ReservationStatus.UNCERTAIN)
    check(legacy("预约成功", "$target · XF5B002") == ReservationStatus.RESERVED)
    check(legacy("预约失败", "$target · 官网提示已有预约") == ReservationStatus.RESERVED)
    check(legacy("演练通过", "$target · 未提交", "开始 · 目标 $target\n18 秒   预约成功") == ReservationStatus.RESERVED)
    check(legacy("演练通过", "$target · 未提交") == ReservationStatus.LEGACY)
    check(ReservationStatus.legacy(target.toString(), "2026-12-24", "预约成功", "2026-12-24", "") ==
        ReservationStatus.NEW)
    println("OK - immediate tomorrow vs next alarm, old results, retry and duplicate protection")
    val reserved = retry.copy(previous = ReservationStatus.RESERVED)
    val empty = ReservationCheck.EMPTY
    val active = ReservationCheck.ACTIVE
    for (old in ReservationStatus.entries) {
        val request = reserved.copy(previous = old)
        check(request.refreshedStatus(request, active, false, false) == ReservationStatus.RESERVED)
        check(request.refreshedStatus(request, empty, false, false) == ReservationStatus.CLEARED)
        for (code in listOf(ReservationCheck.LOGIN, ReservationCheck.VERIFY, ReservationCheck.UNKNOWN)) {
            check(request.refreshedStatus(request, code, false, false) == null)
        }
    }
    val cleared = reserved.copy(previous = ReservationStatus.CLEARED, checkedAt = afternoon.toEpochMilli())
    check(!cleared.previous.blocksRetry && cleared.blocked(false, false) == null)
    check(cleared.copy(seats = emptyList()).blocked(false, false) != null)
    check(cleared.refreshedStatus(cleared, active, false, false) == ReservationStatus.RESERVED)
    for (code in listOf(active, empty)) {
        check(reserved.refreshedStatus(reserved, code, true, false) == null)
        check(reserved.refreshedStatus(reserved, code, false, true) == null)
        for (current in listOf(cleared, reserved.copy(day = target.plusDays(1)),
                reserved.copy(seats = pair.reversed()), reserved.copy(previousRun = at + 1),
                reserved.copy(rehearsalAt = at + 1), reserved.copy(checkedAt = cleared.checkedAt))) {
            check(current.refreshedStatus(reserved, code, false, false) == null)
        }
    }
    fun restored(date: String?, value: String?, time: Long = cleared.checkedAt) =
        ReservationStatus.checked(target, date, value, time)
    check(restored(target.toString(), "CLEARED") == ReservationStatus.CLEARED)
    check(restored(target.toString(), "RESERVED") == ReservationStatus.RESERVED)
    check(restored(target.minusDays(1).toString(), "CLEARED") == null)
    check(restored(target.toString(), "CLEARED", 0L) == null)
    check(restored(null, "CLEARED") == null)
    for (invalid in listOf(null, "", "FAILED", "UNCERTAIN", "LOGIN", "UNKNOWN")) {
        check(restored(target.toString(), invalid) == null)
    }
    println("OK - explicit reservation refresh, retry eligibility, stale checks and persisted dates")
    fun ordered() = Booking(target, pair, false)
    fun Booking.expectBackup() {
        check(index == 1 && seat == "XF5B004" && reload && this.slot.isEmpty() && outcome == null)
        check(command == Command.SCAN && beforeSubmit && !riskyClick)
        submit()
        accept("SUCCESS")
        check(outcome?.title == "预约成功" && outcome!!.detail.contains("XF5B004"))
        check(outcome!!.status == ReservationStatus.RESERVED)
    }
    ordered().apply {
        accept("FREE", slot)
        timeout(false, "点选座位超时，网页未回调")
        expectBackup()
    }
    ordered().apply {
        repeat(100) { accept("LIST"); accept("WAIT", waiting = "ROWS") }
        timeout(false, "查找座位超时")
        expectBackup()
    }
    ordered().apply {
        accept("FREE", slot)
        accept("SELECTED")
        repeat(30) { accept("WAIT", waiting = "BUTTON") }
        check(timeoutReason == "等待预约按钮可用超时")
        expectBackup()
    }
    ordered().apply {
        accept("FREE", slot)
        accept("SELECTED")
        accept("LOST")
        expectBackup()
    }
    ordered().apply {
        submit()
        accept("REJECTED")
        expectBackup()
    }
    ordered().apply {
        timeout(false, "查找座位超时")
        timeout(false, "查找座位超时")
        check(index == 1 && outcome!!.detail.contains("2 个提交前超时"))
        check(outcome!!.status == ReservationStatus.FAILED)
    }
    for (cmd in listOf(Command.OPEN, Command.RULE, Command.SEND, Command.RESULT)) {
        ordered().apply {
            accept("FREE", slot)
            accept("SELECTED")
            accept("PICK_READY")
            if (cmd != Command.OPEN) accept("OPENED")
            if (cmd in setOf(Command.SEND, Command.RESULT)) accept("RULE_READY")
            if (cmd == Command.RESULT) accept("SENT")
            check(command == cmd)
            timeout(riskyClick, "未返回结果")
            accept("REJECTED")
            check(outcome?.title == "预约结果待核实" && index == 0)
            check(outcome!!.status == ReservationStatus.UNCERTAIN)
        }
    }
    for (signal in listOf("LOGIN", "CLOSED", "VERIFY", "EXISTING", "DENIED", "BLOCKED")) {
        ordered().apply {
            accept(signal)
            timeout(false, "超时")
            check(outcome != null && index == 0)
        }
    }
    check(waitLabel("secret input") == "等待页面响应")
    check(Plan.next(Instant.parse("2026-12-24T07:41:00Z"), 16 * 60, target.toString())
        == Instant.parse("2026-12-25T08:00:00Z"))
    println("OK - XF5B002 -> XF5B004, pre-submit timeouts, lost callbacks and uncertain outcomes")
    val login = LoginHistory().record(LoginStatus.ACTIVE,at,true)
    val reminder = at + 6 * LoginHistory.DAY
    check(login.reminderAt == reminder && !login.estimated)
    check(login.projectedEnd == at + 7 * LoginHistory.DAY)
    check(login.record(LoginStatus.ACTIVE,at + 2*LoginHistory.DAY).reminderAt == reminder)
    check(login.record(LoginStatus.UNKNOWN,at+1000L).reminderAt == reminder)
    check(login.record(LoginStatus.REQUIRED,at+1000L).reminderAt == 0L)
    check(login.copy(reminded=true).record(LoginStatus.ACTIVE,reminder+100L).reminderAt == 0L)
    check(login.record(LoginStatus.ACTIVE,at+1000L,true).reminderAt == reminder + 1000L)
    check(LoginHistory().record(LoginStatus.ACTIVE,at).estimated)
    check(LoginPlan.before(at-400_000L,at) == at-300_000L)
    check(LoginPlan.before(at-20_000L,at) == 0L)
    check(LoginPlan.mayCheck(at-300_000L,at-300_000L,at))
    check(!LoginPlan.mayCheck(at-20_000L,at-300_000L,at))
    check(!LoginPlan.wakeInIdle(at-300_000L,at))
    check(Instant.ofEpochMilli(LoginPlan.evening(at)).toString()=="2026-12-31T14:00:00Z")
    println("OK - login reminders, timed probes and 5B seat diagnostics")
    println("OK - Beijing schedule, origins, seat priority, rehearsal, failure and duplicate guards")
}
