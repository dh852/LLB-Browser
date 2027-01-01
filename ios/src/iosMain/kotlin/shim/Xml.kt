package org.xmlpull.v1

import java.io.InputStream
import shim.Charsets
import shim.String
import shim.charset

open class XmlPullParserException(text: String) : Exception(text)

/** A reader of XML that forgives missing and unknown ends of tags, bare "&" and attributes without quotes. */
class XmlPullParser {
    private var source = ""
    private var at = 0
    private val open = ArrayList<String>()
    private val attributes = ArrayList<Pair<String, String>>()
    /** Ends that still have to be told: how many of the open tags. */
    private var ending = 0
    private var isEmptyTag = false
    var eventType = START_DOCUMENT
        private set
    var name: String? = null
        private set
    var text: String = ""
        private set
    /** Counts the tag itself, at its start as well as at its end. */
    val depth get() = open.size
    val attributeCount get() = attributes.size
    fun getAttributeName(i: Int) = attributes[i].first
    fun getAttributeValue(i: Int) = attributes[i].second

    fun setInput(input: InputStream, encoding: String?) {
        val data = input.readBytes()
        fun byte(i: Int) = data.getOrNull(i)?.toInt()?.and(0xFF)
        val isWide = byte(0) == 0xFE && byte(1) == 0xFF || byte(0) == 0xFF && byte(1) == 0xFE
        val head = String(data, 0, minOf(data.size, 256), Charsets.ISO_8859_1)
        val said = encoding ?: Regex("^[^<]*<\\?xml[^>]*encoding=[\"']([\\w-]+)").find(head)?.groupValues?.get(1)
        source = String(data, if (isWide) Charsets.UTF_16 else said?.let { runCatching { charset(it) }.getOrNull() } ?: Charsets.UTF_8).removePrefix("\uFEFF")
    }

    fun next(): Int {
        // The tag that has just ended is left only now, so that its depth could be asked for.
        if (eventType == END_TAG) open.removeAt(open.lastIndex)
        text = ""
        attributes.clear()
        if (isEmptyTag) {
            isEmptyTag = false
            return end()
        }
        if (ending > 0) {
            ending--
            return end()
        }
        val content = StringBuilder()
        while (at < source.length) {
            if (source[at] != '<') {
                val stop = source.indexOf('<', at).let { if (it < 0) source.length else it }
                content.append(plain(source.substring(at, stop)))
                at = stop
                continue
            }
            if (source.startsWith("<!--", at)) { skipTo("-->", 4); continue }
            if (source.startsWith("<![CDATA[", at)) {
                val stop = source.indexOf("]]>", at).let { if (it < 0) source.length else it }
                content.append(source, at + 9, stop)
                at = minOf(source.length, stop + 3)
                continue
            }
            if (source.startsWith("<?", at)) { skipTo("?>", 2); continue }
            if (source.startsWith("<!", at)) { skipDeclaration(); continue }
            val following = source.getOrNull(at + 1)
            if (following == null || following != '/' && !following.isLetter() && following != '_') {
                content.append('<')
                at++
                continue
            }
            if (content.isNotEmpty()) return told(content)
            if (following == '/') {
                val stop = source.indexOf('>', at).let { if (it < 0) source.length else it }
                val tag = source.substring(at + 2, stop).trim()
                at = minOf(source.length, stop + 1)
                val place = open.lastIndexOf(tag)
                // An end without a start means nothing.
                if (place < 0) continue
                ending = open.lastIndex - place
                return end()
            }
            return start()
        }
        if (content.isNotEmpty()) return told(content)
        if (open.isNotEmpty()) return end()
        name = null
        eventType = END_DOCUMENT
        return eventType
    }

    private fun told(content: StringBuilder): Int {
        text = content.toString()
        name = null
        eventType = TEXT
        return eventType
    }

    private fun end(): Int {
        name = open.last()
        eventType = END_TAG
        return eventType
    }

    private fun start(): Int {
        at++
        val tag = word()
        while (true) {
            while (at < source.length && source[at].isWhitespace()) at++
            val c = source.getOrNull(at) ?: break
            if (c == '>') { at++; break }
            if (c == '/') { at++; if (source.getOrNull(at) == '>') { at++; isEmptyTag = true; break }; continue }
            if (c == '<') break
            val key = word()
            if (key.isEmpty()) { at++; continue }
            while (at < source.length && source[at].isWhitespace()) at++
            if (source.getOrNull(at) != '=') { attributes += key to key; continue }
            at++
            while (at < source.length && source[at].isWhitespace()) at++
            val quote = source.getOrNull(at) ?: break
            val value = if (quote == '"' || quote == '\'') {
                val stop = source.indexOf(quote, at + 1).let { if (it < 0) source.length else it }
                source.substring(at + 1, stop).also { at = minOf(source.length, stop + 1) }
            } else {
                val from = at
                while (at < source.length && !source[at].isWhitespace() && source[at] != '>') at++
                source.substring(from, at)
            }
            attributes += key to plain(value)
        }
        open += tag
        name = tag
        eventType = START_TAG
        return eventType
    }

    private fun word(): String {
        val from = at
        while (at < source.length && !source[at].isWhitespace() && source[at] !in "=/><\"'") at++
        return source.substring(from, at)
    }

    private fun skipTo(end: String, from: Int) {
        val stop = source.indexOf(end, at + from)
        at = if (stop < 0) source.length else stop + end.length
    }

    private fun skipDeclaration() {
        var inner = 0
        while (at < source.length) {
            when (source[at++]) {
                '[' -> inner++
                ']' -> inner--
                '>' -> if (inner <= 0) return
            }
        }
    }

    companion object {
        const val START_DOCUMENT = 0
        const val END_DOCUMENT = 1
        const val START_TAG = 2
        const val END_TAG = 3
        const val TEXT = 4
        const val FEATURE_PROCESS_NAMESPACES = "namespaces"
        private val CODE = Regex("&(#x?[0-9A-Fa-f]+|[A-Za-z][A-Za-z0-9]*);")
        private val NAMED = mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0", "mdash" to "—", "ndash" to "–", "laquo" to "«", "raquo" to "»",
            "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "bdquo" to "„", "copy" to "©", "shy" to "\u00AD", "eacute" to "é", "egrave" to "è",
            "agrave" to "à", "ccedil" to "ç", "uuml" to "ü", "ouml" to "ö", "auml" to "ä", "szlig" to "ß", "deg" to "°", "bull" to "•", "middot" to "·", "sect" to "§", "times" to "×",
        )

        fun plain(text: String): String = if ('&' !in text) text else CODE.replace(text) { match ->
            val code = match.groupValues[1]
            if (code[0] != '#') return@replace NAMED[code] ?: match.value
            val number = if (code[1] == 'x' || code[1] == 'X') code.substring(2).toIntOrNull(16) else code.substring(1).toIntOrNull()
            when {
                number == null || number !in 1..0x10FFFF -> ""
                number < 0x10000 -> number.toChar().toString()
                else -> charArrayOf(((number - 0x10000 shr 10) + 0xD800).toChar(), ((number - 0x10000 and 0x3FF) + 0xDC00).toChar()).concatToString()
            }
        }
    }

    fun setFeature(@Suppress("UNUSED_PARAMETER") name: String, @Suppress("UNUSED_PARAMETER") isOn: Boolean) = Unit
}
