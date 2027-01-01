package android.text.format

import android.content.Context
import java.util.Date
import java.util.Locale
import platform.Foundation.NSByteCountFormatter
import platform.Foundation.NSByteCountFormatterCountStyleFile
import platform.Foundation.NSCalendar
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.NSRelativeDateTimeFormatter
import platform.Foundation.NSRelativeDateTimeFormatterStyleNamed
import platform.Foundation.NSDateComponents
import java.time.Instant
import java.time.ZoneId

object Formatter {
    fun formatShortFileSize(context: Context, bytes: Long): String = NSByteCountFormatter.stringFromByteCount(bytes, NSByteCountFormatterCountStyleFile)
}

object DateUtils {
    const val DAY_IN_MILLIS = 86_400_000L
    const val FORMAT_SHOW_DATE = 1
    const val FORMAT_SHOW_WEEKDAY = 2

    fun getRelativeTimeSpanString(time: Long, now: Long, step: Long): CharSequence {
        fun day(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
        val formatter = NSRelativeDateTimeFormatter()
        formatter.locale = Locale.getDefault().native
        formatter.dateTimeStyle = NSRelativeDateTimeFormatterStyleNamed
        return formatter.localizedStringFromDateComponents(NSDateComponents().apply { this.day = day(time) - day(now) })
    }

    fun formatDateTime(context: Context, time: Long, flags: Int): String = formatter("EEEEdMMMM").stringFromDate(Date(time).native)

    internal fun formatter(parts: String) = NSDateFormatter().apply {
        locale = Locale.getDefault().native
        setLocalizedDateFormatFromTemplate(parts)
    }
}

class DateFormat(private val formatter: NSDateFormatter) {
    fun format(date: Date): String = formatter.stringFromDate(date.native)
    companion object {
        fun getTimeFormat(context: Context) = DateFormat(NSDateFormatter().apply { dateStyle = NSDateFormatterNoStyle; timeStyle = NSDateFormatterShortStyle })
    }
}
