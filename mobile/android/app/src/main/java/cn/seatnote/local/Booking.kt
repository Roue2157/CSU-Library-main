package cn.seatnote.local

import java.time.LocalDate

enum class Command(val label: String, val timeoutMs: Long) {
    SCAN("查找座位", 24_000L),
    SELECT("点选座位", 8_000L),
    CHECK("核对已选座位", 9_000L),
    OPEN("打开预约须知", 9_000L),
    RULE("等待预约须知", 20_000L),
    SEND("确认预约", 10_000L),
    RESULT("等待预约回执", 22_000L)
}

// Never put arbitrary website text, URLs or account data into the local log.
fun waitLabel(value: String): String = when (value) {
    "BROWSER" -> "等待官网加载"
    "ZONE" -> "等待区域列表"
    "CARD" -> "等待区域预约按钮"
    "SLOT" -> "等待次日日期和时段"
    "ROWS" -> "等待座位列表"
    "ITEM" -> "等待目标座位"
    "PICK" -> "等待官网标记已选"
    "BUTTON" -> "等待预约按钮可用"
    "OVERLAY" -> "等待加载提示消失"
    "RULES" -> "等待预约须知"
    "ACK" -> "等待须知确认按钮"
    "RECEIPT" -> "等待预约回执"
    "SCRIPT" -> "页面未返回可识别状态"
    else -> "等待页面响应"
}

enum class ReservationCheck { ACTIVE, EMPTY, LOGIN, VERIFY, UNKNOWN }

enum class ReservationStatus {
    NEW, FAILED, RESERVED, UNCERTAIN, LEGACY, CLEARED;

    val blocksRetry get() = this == RESERVED || this == UNCERTAIN

    companion object {
        // Only a verified result for this target date may supersede the execution history.
        fun checked(day: LocalDate, checkedDay: String?, status: String?, checkedAt: Long): ReservationStatus? {
            if (checkedDay != day.toString() || checkedAt <= 0L) return null
            return when (status) {
                RESERVED.name -> RESERVED
                CLEARED.name -> CLEARED
                else -> null
            }
        }

        // Only pre-0.5 versions lack a separate result for the last real attempt.
        fun legacy(day: String, lastDay: String, title: String, detail: String, trace: String): ReservationStatus {
            if (day != lastDay) return NEW
            val result = when {
                trace.lineSequence().first().contains("目标 $day") -> trace.substringAfterLast('\n')
                detail.startsWith(day) -> "$title $detail"
                else -> return LEGACY
            }
            return when {
                "预约结果待核实" in result -> UNCERTAIN
                "预约成功" in result || "已有预约" in result -> RESERVED
                "预约失败" in result -> FAILED
                else -> LEGACY
            }
        }
    }
}

data class Outcome(val title: String, val detail: String,
                   val status: ReservationStatus = ReservationStatus.FAILED) {
    companion object {
        fun uncertain(detail: String) = Outcome("预约结果待核实", detail, ReservationStatus.UNCERTAIN)
    }
}

/** What the user actually reviewed before pressing the single-use confirmation. */
data class ImmediateRequest(val day: LocalDate, val seats: List<String>, val previous: ReservationStatus,
                            val previousRun: Long, val rehearsalAt: Long, val checkedAt: Long = 0L) {
    fun refreshedStatus(snapshot: ImmediateRequest, result: ReservationCheck,
                        running: Boolean, checkingLogin: Boolean): ReservationStatus? {
        // A late callback must not override a newer booking, a day rollover or another check.
        if (running || checkingLogin || this != snapshot) return null
        return when (result) {
            ReservationCheck.ACTIVE -> ReservationStatus.RESERVED
            ReservationCheck.EMPTY -> ReservationStatus.CLEARED
            ReservationCheck.LOGIN, ReservationCheck.VERIFY, ReservationCheck.UNKNOWN -> null
        }
    }

    fun blocked(running: Boolean, checkingLogin: Boolean): String? = when {
        running -> "预约或演练正在执行，请等本次结果。"
        checkingLogin -> "正在检测登录，请稍后再试。"
        seats.isEmpty() -> "请先添加常用座位。"
        previous == ReservationStatus.RESERVED -> "$day 已有预约记录，本次不会重复提交。"
        previous == ReservationStatus.UNCERTAIN -> "$day 的预约结果待核实，可能已提交。请先在官网核对。"
        else -> null
    }
}

/** One ordered pass. Only a definitive negative answer permits advancing after a click. */
class Booking(val day: LocalDate, val seats: List<String>, val rehearsal: Boolean) {
    init { require(seats.isNotEmpty()) }
    var index = 0
        private set
    val seat get() = seats[index]
    var command = Command.SCAN
        private set
    var slot = ""
        private set
    var outcome: Outcome? = null
        private set
    var reload = false
        private set
    private var last = ""
    private var repeats = 0
    private var attempted = false
    private var timedOut = 0
    private var lastTimeout = ""
    private var missing = 0
    private var lastMissing = ""
    private var lastCount = 0
    var timeoutReason: String? = null
        private set
    val beforeSubmit get() = !attempted &&
        (command == Command.SCAN || command == Command.SELECT ||
            command == Command.CHECK || command == Command.OPEN)
    val needsLogin get() = last == "LOGIN"
    val awaitingAnswer get() = command == Command.RESULT
    val riskyClick get() = command == Command.OPEN || command == Command.SEND

    fun interrupted(reason: String): Outcome = if (awaitingAnswer || attempted)
        Outcome.uncertain("$day · $seat 可能已提交，请先查官网记录。$reason")
    else failure(reason)

    private fun failure(reason: String) =
        Outcome(if (rehearsal) "演练未通过" else "预约失败", "$day · $seat  $reason")

    // An OPEN or SEND evaluation whose callback was lost might have submitted.
    // Only a definite pre-submit timeout can safely move on to another candidate.
    fun timeout(inFlightClick: Boolean, why: String) {
        if (outcome != null) return
        timeoutReason = why
        if (inFlightClick) {
            outcome = Outcome.uncertain("$day · $seat  $why，可能已提交，请查官网记录。")
            return
        }
        if (needsLogin) {
            outcome = interrupted("请在「官网查座」重新登录。")
            return
        }
        if (!beforeSubmit) {
            outcome = interrupted("$why，已停止。")
            return
        }
        if (last == "CLOSED") {
            outcome = failure("官网未开放明天的预约。")
            return
        }
        timedOut++
        lastTimeout = "$seat $why"
        advance(restart = true)
    }

    private fun advance(restart: Boolean = false) {
        attempted = false
        if (index == seats.lastIndex) {
            val count = seats.size
            if (timedOut > 0) {
                val summary = if (count == 1) "$lastTimeout，未提交。"
                    else "已检查 $count 个座位，其中 $timedOut 个提交前超时。$lastTimeout。"
                outcome = Outcome(if (rehearsal) "演练未通过" else "预约失败", "$day · $summary")
                return
            }
            val reason = when {
                count == 1 && lastMissing.isNotEmpty() -> lastMissing
                count == 1 -> "该座位已占用或暂不可约。"
                missing == 0 -> "已检查 $count 个座位，均已占用或暂不可约。"
                else -> "共 $count 个，$missing 个未匹配。$lastMissing"
            }
            outcome = failure(reason)
            return
        }
        index++
        slot = ""
        command = Command.SCAN
        reload = restart
        last = ""
        repeats = 0
        lastCount = 0
    }

    // Called once per WebView response. A delayed or missing response never replays a click.
    fun accept(signal: String, time: String = "", count: Int = 0, waiting: String = "") {
        if (outcome != null) return
        reload = false
        timeoutReason = null
        if (signal == last && count == lastCount) repeats++ else { last = signal; repeats = 1 }
        lastCount = count
        if (signal == "SUCCESS" && (attempted || awaitingAnswer)) {
            outcome = Outcome("预约成功", "$day · $seat · $slot，优先级第 ${index + 1} 位。", ReservationStatus.RESERVED)
            return
        }
        if (signal == "REJECTED" && (attempted || awaitingAnswer)) {
            advance(restart = true)
            return
        }
        if (signal == "EXISTING" || signal == "DENIED" || signal == "FAILED") {
            outcome = when (signal) {
                "EXISTING" -> failure("官网提示已有预约，请查看记录。").copy(status = ReservationStatus.RESERVED)
                "DENIED" -> failure("官网限制预约，请检查开放时间和预约资格。")
                else -> failure("官网明确返回预约失败，请打开官网核对。")
            }
            return
        }
        when (signal) {
            "LOGIN" -> if (repeats >= 12) outcome = interrupted("请在「官网查座」重新登录。")
            "VERIFY" -> outcome = interrupted("官网需要本人验证，请打开官网。")
            "MISMATCH" -> outcome = interrupted("校区、日期、时段或座号与计划不符。")
            "BLOCKED" -> outcome = interrupted("无法确认官网操作，已停止。")
            "NAVIGATED", "ENTERED", "LIST" -> if (repeats > 2)
                timeout(false, "官网页面切换超时")
            "CLOSED" -> if (repeats >= 4) outcome = interrupted("官网未开放明天的预约。")
            "WAIT" -> if (repeats >= 30) timeout(false, "${waitLabel(waiting)}超时")
            "RULE_WAIT" -> if (repeats >= 30) outcome = failure("须知需要本人确认，未继续。")
            "TAKEN", "ABSENT", "AREA_MISSING" -> if (command == Command.SCAN) {
                if (signal == "TAKEN") advance()
                else if (repeats >= 8 && count > 0) {
                    missing++
                    val room = "${seat[2]}楼${seat[3]}区"
                    lastMissing = if (signal == "AREA_MISSING")
                        "官网已显示 $count 个区域，未匹配到$room。请核对校区及区域筛选。"
                    else "$room 已识别 $count 个座号，未匹配到 $seat。请核对次日列表。"
                    advance()
                }
            } else outcome = interrupted("座位页面发生变化。")
            "FREE" -> if (command == Command.SCAN && validSlot(time)) {
                slot = time
                if (rehearsal) {
                    outcome = Outcome("演练通过 · 未提交", "$day · $seat · $slot，官网显示可选。")
                } else command = Command.SELECT
            } else outcome = interrupted("无法确认预约时段。")
            "SELECTED" -> if (command == Command.SELECT) command = Command.CHECK
                else outcome = interrupted("选座步骤异常。")
            "PICK_READY" -> if (command == Command.CHECK) command = Command.OPEN
                else outcome = interrupted("选座核对步骤异常。")
            "OPENED" -> if (command == Command.OPEN) {
                attempted = true
                command = Command.RULE
            } else outcome = interrupted("预约步骤异常。")
            "RULE_READY" -> if (command == Command.RULE) {
                attempted = false
                command = Command.SEND
            } else outcome = interrupted("出现意外确认窗口。")
            "SENT" -> if (command == Command.SEND) {
                attempted = true
                command = Command.RESULT
            } else outcome = interrupted("提交步骤异常。")
            "LOST" -> if (command in setOf(Command.SELECT, Command.CHECK, Command.OPEN)) advance(true)
                else outcome = interrupted("选座状态异常。")
            else -> outcome = interrupted("无法识别官网页面。")
        }
    }

    companion object {
        private val timePattern = Regex("""(?:[01]\d|2[0-3]):[0-5]\d - (?:(?:[01]\d|2[0-3]):[0-5]\d|24:00)""")
        fun validSlot(s: String) = timePattern.matches(s) && s.take(5) < s.takeLast(5)
    }
}
