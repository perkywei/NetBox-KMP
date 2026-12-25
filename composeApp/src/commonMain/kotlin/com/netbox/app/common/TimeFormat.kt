package com.netbox.app.common

import kotlin.math.roundToLong

/** Pure-Kotlin civil date formatting, usable on JVM and Kotlin/Native. */
object TimeFormat {

    fun format(pattern: String, epochMillis: Long): String {
        val days = epochMillis.floorDiv(86_400_000L)
        val millisOfDay = epochMillis.mod(86_400_000L)
        val (year, month, day) = civilFromDays(days)
        val hour = millisOfDay / 3_600_000L
        val minute = (millisOfDay / 60_000L) % 60L
        val second = (millisOfDay / 1_000L) % 60L

        val sb = StringBuilder()
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\'' && i + 1 < pattern.length && pattern[i + 1] == '\'') {
                sb.append('\'')
                i += 2
                continue
            }
            if (ch == '\'') {
                var j = i + 1
                while (j < pattern.length && pattern[j] != '\'') j++
                sb.append(pattern, i + 1, j)
                i = if (j < pattern.length) j + 1 else j
                continue
            }
            val runStart = i
            while (i < pattern.length && pattern[i] == ch) i++
            val len = i - runStart
            when (ch) {
                'y' -> sb.append(pad(year, len))
                'M' -> sb.append(pad(month, len))
                'd' -> sb.append(pad(day, len))
                'H' -> sb.append(pad(hour, len))
                'm' -> sb.append(pad(minute, len))
                's' -> sb.append(pad(second, len))
                else -> sb.append(pattern, runStart, i)
            }
        }
        return sb.toString()
    }

    private fun pad(value: Long, width: Int): String {
        val s = value.toString()
        return if (s.length >= width) s else "0".repeat(width - s.length) + s
    }

    /** Inverse of civilFromDays (Howard Hinnant's days_from_civil). */
    fun daysFromCivil(y0: Long, month: Long, day: Long): Long {
        val y = y0 - if (month <= 2) 1 else 0
        val era = if (y >= 0) y / 400 else (y - 399) / 400
        val yoe = y - era * 400
        val mp = month + if (month > 2) -3 else 9
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    fun epochMillis(
        year: Long, month: Long, day: Long,
        hour: Long, minute: Long, second: Long,
        millis: Long = 0L,
    ): Long = daysFromCivil(year, month, day) * 86_400_000L +
        hour * 3_600_000L + minute * 60_000L + second * 1_000L + millis

    fun oneDecimal(value: Double): String {
        val scaled = (value * 10.0).roundToLong()
        return "${scaled / 10}.${scaled % 10}"
    }

    /** Howard Hinnant's civil_from_days algorithm (proleptic Gregorian, UTC). */
    private fun civilFromDays(z0: Long): Triple<Long, Long, Long> {
        val z = z0 + 719_468L
        val era = if (z >= 0) z / 146_097L else (z - 146_096L) / 146_097L
        val doe = z - era * 146_097L
        val yoe = (doe - doe / 1460L + doe / 36_524L - doe / 146_096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val d = doy - (153L * mp + 2L) / 5L + 1L
        val m = mp + if (mp < 10) 3L else -9L
        return Triple(if (m <= 2) y + 1 else y, m, d)
    }
}
