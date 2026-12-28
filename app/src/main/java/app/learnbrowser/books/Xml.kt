package app.learnbrowser.books

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream

/** A parser that forgives what books often get wrong. It finds the encoding itself. */
internal fun parserOf(input: InputStream): XmlPullParser = Xml.newPullParser().apply {
    // Books forget to declare prefixes, so names are compared without them.
    setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    runCatching { setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
    setInput(input, null)
}

internal val XmlPullParser.tag: String get() = name.orEmpty().substringAfter(':').lowercase()

/** An attribute by its name without the prefix. */
internal fun XmlPullParser.attribute(name: String): String? =
    (0 until attributeCount).firstOrNull { getAttributeName(it).substringAfter(':') == name }?.let(::getAttributeValue)

internal fun escape(text: String) =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

internal fun oneLine(text: String) = text.replace(Regex("\\s+"), " ").trim()
