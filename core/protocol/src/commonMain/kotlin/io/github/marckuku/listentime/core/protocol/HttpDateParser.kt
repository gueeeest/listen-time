package io.github.marckuku.listentime.core.protocol

import io.github.marckuku.listentime.core.model.dartTrim

internal const val MaxDartDate = 8_640_000_000_000_000L

private val MonthIndex = mapOf(
    "Jan" to 1, "Feb" to 2, "Mar" to 3, "Apr" to 4,
    "May" to 5, "Jun" to 6, "Jul" to 7, "Aug" to 8,
    "Sep" to 9, "Oct" to 10, "Nov" to 11, "Dec" to 12,
)

private val ShortWeekdays = setOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val LongWeekdays = setOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

private val Rfc1123Regex = Regex("^([A-Za-z]{3}), ([0-9]{2}) ([A-Za-z]{3}) ([0-9]{4}) ([0-9]{2}):([0-9]{2}):([0-9]{2}) GMT$")
private val Rfc850Regex = Regex("^([A-Za-z]+), ([0-9]{2})-([A-Za-z]{3})-([0-9]{2,4}) ([0-9]{2}):([0-9]{2}):([0-9]{2}) GMT$")
private val AsctimeRegex = Regex("^([A-Za-z]{3}) ([A-Za-z]{3}) {1,2}([0-9]{1,2}) ([0-9]{2}):([0-9]{2}):([0-9]{2}) ([0-9]{4})$")

/**
 * The server's cooldown in milliseconds, with no policy cap: values past Dart's DateTime range saturate at the
 * latest representable deadline. Null when the header is absent or is neither seconds nor an HTTP date.
 */
internal fun parseRetryAfter(header: String?, now: Long): Long? {
    val value = header?.dartTrim()?.takeIf { it.isNotEmpty() } ?: return null
    val cap = (MaxDartDate - now).coerceAtLeast(0L)
    if (value.all { it in '0'..'9' }) {
        val trimmed = value.trimStart('0')
        if (trimmed.isEmpty()) return 0L
        val maxSeconds = cap / 1000L
        val seconds = trimmed.toLongOrNull()
        return if (seconds == null || seconds > maxSeconds) cap else minOf(seconds * 1000L, cap)
    }
    val epochMillis = parseHttpDateMillis(value) ?: return null
    return (epochMillis - now).coerceAtLeast(0L)
}

internal fun parseHttpDateMillis(value: String): Long? {
    Rfc1123Regex.matchEntire(value)?.let { m ->
        val dayName = m.groupValues[1]
        if (dayName !in ShortWeekdays) return null
        val day = m.groupValues[2].toInt()
        val month = MonthIndex[m.groupValues[3]] ?: return null
        val year = m.groupValues[4].toInt()
        val hour = m.groupValues[5].toInt()
        val minute = m.groupValues[6].toInt()
        val second = m.groupValues[7].toInt()
        return utcMillisOrNull(year, month, day, hour, minute, second)
    }
    Rfc850Regex.matchEntire(value)?.let { m ->
        val dayName = m.groupValues[1]
        if (dayName !in LongWeekdays) return null
        val day = m.groupValues[2].toInt()
        val month = MonthIndex[m.groupValues[3]] ?: return null
        val rawYear = m.groupValues[4]
        val year = when (rawYear.length) {
            2 -> {
                val two = rawYear.toInt()
                if (two >= 70) 1900 + two else 2000 + two
            }
            4 -> rawYear.toInt()
            else -> return null
        }
        val hour = m.groupValues[5].toInt()
        val minute = m.groupValues[6].toInt()
        val second = m.groupValues[7].toInt()
        return utcMillisOrNull(year, month, day, hour, minute, second)
    }
    AsctimeRegex.matchEntire(value)?.let { m ->
        val dayName = m.groupValues[1]
        if (dayName !in ShortWeekdays) return null
        val month = MonthIndex[m.groupValues[2]] ?: return null
        val day = m.groupValues[3].toInt()
        val hour = m.groupValues[4].toInt()
        val minute = m.groupValues[5].toInt()
        val second = m.groupValues[6].toInt()
        val year = m.groupValues[7].toInt()
        return utcMillisOrNull(year, month, day, hour, minute, second)
    }
    return null
}

private fun isLeapYear(year: Int): Boolean =
    (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

private fun daysInMonth(year: Int, month: Int): Int = when (month) {
    1, 3, 5, 7, 8, 10, 12 -> 31
    4, 6, 9, 11 -> 30
    2 -> if (isLeapYear(year)) 29 else 28
    else -> 0
}

/** Howard Hinnant's civil-from-days inverse: converts a validated UTC civil date/time to epoch ms. */
private fun utcMillisOrNull(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long? {
    if (month !in 1..12) return null
    if (day !in 1..daysInMonth(year, month)) return null
    if (hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
    val y = (year - if (month <= 2) 1 else 0).toLong()
    val era = (if (y >= 0) y else y - 399) / 400
    val yoe = y - era * 400
    val m = month.toLong()
    val doy = (153 * (m + if (m > 2) -3 else 9) + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    val days = era * 146097 + doe - 719468
    return ((days * 86_400L) + (hour * 3600L) + (minute * 60L) + second) * 1000L
}

/** Parses signed decimal or 0x-hex integer into a 64-bit signed Long without overflow. */
internal fun parseExactLong(raw: String): Long? {
    val text = raw.dartTrim()
    if (text.isEmpty()) return null
    val negative = text.startsWith('-')
    val unsigned = if (text.startsWith('+') || negative) text.drop(1) else text
    val hex = unsigned.startsWith("0x", ignoreCase = true)
    val digits = if (hex) unsigned.drop(2) else unsigned
    if (digits.isEmpty()) return null
    val radix = if (hex) 16 else 10
    val trimmed = digits.trimStart('0')
    if (trimmed.isEmpty()) return 0L
    // Build using negative accumulator to handle Long.MIN_VALUE cleanly.
    var acc = 0L
    val limit = if (negative) Long.MIN_VALUE else -Long.MAX_VALUE
    val multMin = limit / radix
    for (ch in trimmed) {
        val digit = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> if (hex) ch - 'a' + 10 else return null
            in 'A'..'F' -> if (hex) ch - 'A' + 10 else return null
            else -> return null
        }
        if (acc < multMin) return null
        acc *= radix
        if (acc < limit + digit) return null
        acc -= digit
    }
    return if (negative) acc else -acc
}

/** Overflow-safe check for |a - b| < limit where limit >= 0. */
internal fun absDiffLessThan(a: Long, b: Long, limit: Long): Boolean {
    val diff = if (a >= b) a.toULong() - b.toULong() else b.toULong() - a.toULong()
    return diff < limit.toULong()
}
