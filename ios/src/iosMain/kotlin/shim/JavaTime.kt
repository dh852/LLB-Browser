package java.time

import platform.Foundation.NSDate
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone

object ZoneId { fun systemDefault() = this }

class LocalDate(private val day: Long) {
    fun toEpochDay() = day
    fun minusDays(count: Long) = LocalDate(day - count)
    override fun equals(other: Any?) = other is LocalDate && other.day == day
    override fun hashCode() = day.hashCode()
    companion object {
        fun now() = Instant.now().atZone(ZoneId).toLocalDate()
        fun ofEpochDay(day: Long) = LocalDate(day)
    }
}

class ZonedDateTime(private val millis: Long) {
    fun toLocalDate(): LocalDate {
        val shift = NSTimeZone.localTimeZone.secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(millis / 1000.0))
        return LocalDate((millis + shift * 1000).floorDiv(86_400_000L))
    }
}

class Instant(private val millis: Long) {
    fun atZone(zone: ZoneId) = ZonedDateTime(millis)
    companion object {
        fun ofEpochMilli(millis: Long) = Instant(millis)
        fun now() = Instant(shim.System.currentTimeMillis())
    }
}
