package app.kosh.data

import java.time.LocalDate
import java.time.YearMonth

/** Pure date-stepping logic for weekly, monthly, quarterly, and yearly recurring rules. */
object RecurringSchedule {
    private fun dayIn(m: YearMonth, day: Int): LocalDate = m.atDay(minOf(day.coerceIn(1, 31), m.lengthOfMonth()))

    /** Parses `lastPosted` whether stored as `yyyy-MM-dd` or legacy `yyyy-MM`. */
    fun lastDate(r: Recurring): LocalDate? {
        val raw = r.lastPosted?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { LocalDate.parse(raw) }.getOrNull()
            ?: runCatching { dayIn(YearMonth.parse(raw), r.dayOfMonth) }.getOrNull()
    }

    /** Advances [from] by one cadence interval, keeping the target day-of-month where applicable. */
    fun step(from: LocalDate, r: Recurring): LocalDate = when (r.cadence) {
        Cadence.WEEKLY -> from.plusWeeks(1)
        Cadence.MONTHLY -> dayIn(YearMonth.from(from).plusMonths(1), r.dayOfMonth)
        Cadence.QUARTERLY -> dayIn(YearMonth.from(from).plusMonths(3), r.dayOfMonth)
        Cadence.YEARLY -> dayIn(YearMonth.from(from).plusYears(1), r.dayOfMonth)
    }

    private fun seedAnchor(r: Recurring, today: LocalDate): LocalDate = when (r.cadence) {
        Cadence.WEEKLY -> {
            val targetDow = r.dayOfMonth.coerceIn(1, 7)
            val diff = (today.dayOfWeek.value - targetDow + 7) % 7
            today.minusDays(diff.toLong()).minusWeeks(1)
        }
        Cadence.MONTHLY -> dayIn(YearMonth.from(today).minusMonths(1), r.dayOfMonth)
        Cadence.QUARTERLY -> dayIn(YearMonth.from(today).minusMonths(3), r.dayOfMonth)
        Cadence.YEARLY -> dayIn(YearMonth.from(today).minusYears(1), r.dayOfMonth)
    }

    /** All dates up to and including [today] that have not been posted yet. */
    fun dueDates(r: Recurring, today: LocalDate): List<LocalDate> {
        if (r.paused) return emptyList()
        var cursor = lastDate(r) ?: seedAnchor(r, today)
        val out = ArrayList<LocalDate>()
        var guard = 0
        while (guard++ < 52) {
            val next = step(cursor, r)
            if (next > today) break
            out += next
            cursor = next
        }
        return out
    }

    /** The next scheduled date on or after [today]. */
    fun nextDue(r: Recurring, today: LocalDate): LocalDate {
        var cursor = lastDate(r) ?: seedAnchor(r, today)
        var guard = 0
        while (guard++ < 100) {
            val next = step(cursor, r)
            if (next >= today) return next
            cursor = next
        }
        return today
    }

    /** Initial `lastPosted` anchor when creating a new recurring rule so it starts on the next occurrence. */
    fun initialAnchor(cadence: Cadence, dayOfMonth: Int, today: LocalDate): String = when (cadence) {
        Cadence.WEEKLY -> {
            val targetDow = dayOfMonth.coerceIn(1, 7)
            val diff = (today.dayOfWeek.value - targetDow + 7) % 7
            // If today is the chosen weekday, anchor a week back so today posts; otherwise anchor on the last occurrence.
            (if (diff == 0) today.minusWeeks(1) else today.minusDays(diff.toLong())).toString()
        }
        Cadence.MONTHLY -> {
            val thisMonth = dayIn(YearMonth.from(today), dayOfMonth)
            (if (thisMonth >= today) dayIn(YearMonth.from(today).minusMonths(1), dayOfMonth) else thisMonth).toString()
        }
        Cadence.QUARTERLY -> {
            val thisMonth = dayIn(YearMonth.from(today), dayOfMonth)
            (if (thisMonth >= today) dayIn(YearMonth.from(today).minusMonths(3), dayOfMonth) else thisMonth).toString()
        }
        Cadence.YEARLY -> {
            val thisMonth = dayIn(YearMonth.from(today), dayOfMonth)
            (if (thisMonth >= today) dayIn(YearMonth.from(today).minusYears(1), dayOfMonth) else thisMonth).toString()
        }
    }
}
