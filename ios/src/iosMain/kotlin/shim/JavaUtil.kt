package java.util

import platform.Foundation.NSDate
import platform.Foundation.NSLocale
import platform.Foundation.NSLocaleIdentifier
import platform.Foundation.NSUUID
import platform.Foundation.currentLocale
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localeWithLocaleIdentifier
import platform.Foundation.localizedStringForLanguageCode
import platform.Foundation.preferredLanguages

class Locale(val tag: String) {
    val language: String get() = tag.substringBefore('-').substringBefore('_').lowercase()
    val native: NSLocale get() = NSLocale.localeWithLocaleIdentifier(tag)
    fun getDisplayLanguage(inLocale: Locale): String = inLocale.native.localizedStringForLanguageCode(language) ?: language
    fun toLanguageTag() = tag
    override fun equals(other: Any?) = other is Locale && other.tag == tag
    override fun hashCode() = tag.hashCode()

    companion object {
        val ENGLISH = Locale("en")
        val US = Locale("en-US")
        val ROOT = Locale("en-US")
        /** Set by the choice of the interface language. */
        var chosen: Locale? = null
        fun system() = Locale(NSLocale.preferredLanguages.firstOrNull() as? String ?: "en")
        fun getDefault(): Locale = chosen ?: system()
        fun forLanguageTag(tag: String) = Locale(tag)
    }
}

class Date(val time: Long) {
    val native: NSDate get() = NSDate.dateWithTimeIntervalSince1970(time / 1000.0)
}

class UUID(private val text: String) {
    override fun toString() = text
    companion object { fun randomUUID() = UUID(NSUUID().UUIDString.lowercase()) }
}
