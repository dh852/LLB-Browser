package java.text

import java.util.Date
import java.util.Locale
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterLongStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSNumber
import platform.Foundation.NSNumberFormatter
import platform.Foundation.NSNumberFormatterDecimalStyle
import platform.Foundation.NSString
import platform.Foundation.decomposedStringWithCanonicalMapping
import platform.Foundation.numberWithLongLong
import platform.Foundation.precomposedStringWithCanonicalMapping

class DateFormat {
    private val formatter = NSDateFormatter().apply { locale = Locale.getDefault().native; dateStyle = NSDateFormatterLongStyle; timeStyle = NSDateFormatterNoStyle }
    fun format(date: Date): String = formatter.stringFromDate(date.native)
    companion object { const val LONG = 1; fun getDateInstance(style: Int) = DateFormat() }
}

class NumberFormat {
    private val formatter = NSNumberFormatter().apply { locale = Locale.getDefault().native; numberStyle = NSNumberFormatterDecimalStyle }
    fun format(value: Int): String = formatter.stringFromNumber(NSNumber.numberWithLongLong(value.toLong())).orEmpty()
    fun format(value: Long): String = formatter.stringFromNumber(NSNumber.numberWithLongLong(value)).orEmpty()
    companion object { fun getIntegerInstance() = NumberFormat() }
}

object Normalizer {
    enum class Form { NFD, NFC }
    @Suppress("CAST_NEVER_SUCCEEDS")
    fun normalize(text: String, form: Form): String = (text as NSString).run { if (form == Form.NFD) decomposedStringWithCanonicalMapping else precomposedStringWithCanonicalMapping }
}
