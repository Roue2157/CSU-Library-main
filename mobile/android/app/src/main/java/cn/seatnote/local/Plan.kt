package cn.seatnote.local

import java.net.URI
import java.text.Normalizer
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

object Plan {
    val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    const val DEFAULT_MINUTE = 6 * 60 + 30
    const val HOME = "https://libzw.csu.edu.cn/h5/"
    private val seatPattern = Regex("XF[1-7][A-Z][0-9]{3}")
    private val spacedSeat = Regex("""X\s*F\s*[1-7]\s*[A-Z]\s*\d\s*\d\s*\d""")
    private val separators = Regex("[\\s,，、;；]+")
    private val hosts = setOf("libzw.csu.edu.cn", "ca.csu.edu.cn")

    fun parse(raw: String): List<String> {
        val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC).uppercase(Locale.ROOT)
            .replace("\u200B", "").replace("\uFEFF", "")
        val seats = spacedSeat.replace(normalized) { hit -> hit.value.filterNot(Char::isWhitespace) }
            .split(separators).filter(String::isNotEmpty).distinct()
        require(seats.all { seatPattern.matches(it) }) { "座号需包含 XF、楼层、区域字母和三位编号" }
        return seats
    }

    fun hhmm(minute: Int): String = LocalTime.of(minute / 60, minute % 60)
        .format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))

    fun next(now: Instant, minute: Int, lastDay: String = ""): Instant {
        val today = now.atZone(zone).toLocalDate()
        val target = today.atTime(minute / 60, minute % 60).atZone(zone)
        val next = if (target.toInstant() > now) target else target.plusDays(1)
        return (if (next.toLocalDate().plusDays(1).toString() == lastDay) next.plusDays(1) else next).toInstant()
    }

    fun tomorrow(at: Instant = Instant.now()): LocalDate = at.atZone(zone).toLocalDate().plusDays(1)

    fun validTrigger(at: Long, now: Long, minute: Int): Boolean {
        if (at <= 0 || now < at) return false
        val scheduled = Instant.ofEpochMilli(at).atZone(zone)
        return scheduled.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate() &&
            scheduled.hour * 60 + scheduled.minute == minute
    }

    fun host(url: String?): String? = runCatching {
        val uri = URI(url ?: return null)
        val name = uri.host?.lowercase(Locale.ROOT)
        if (uri.scheme.equals("https", true) && name in hosts && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443) && !uri.isOpaque) name else null
    }.getOrNull()
}
