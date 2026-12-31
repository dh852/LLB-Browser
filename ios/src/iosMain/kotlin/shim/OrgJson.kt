package org.json

class JSONException(message: String) : RuntimeException(message)

/** Reads and writes JSON the way Android's own class does. */
class JSONObject() {
    internal val map = LinkedHashMap<String, Any?>()

    constructor(text: String) : this() {
        val parsed = Parser(text).whole() as? JSONObject ?: throw JSONException("not an object")
        map.putAll(parsed.map)
    }

    fun put(name: String, value: Any?): JSONObject = apply { if (value == null) map.remove(name) else map[name] = value }
    fun putOpt(name: String?, value: Any?): JSONObject = apply { if (name != null && value != null) map[name] = value }
    fun has(name: String) = name in map
    fun isNull(name: String) = map[name].let { it == null || it === NULL }
    fun opt(name: String): Any? = map[name]
    fun remove(name: String) = map.remove(name)
    fun keys(): Iterator<String> = map.keys.iterator()
    fun length() = map.size
    fun get(name: String): Any = map[name] ?: throw JSONException("no $name")
    fun getString(name: String): String = get(name).let { it as? String ?: it.toString() }
    fun getInt(name: String): Int = number(get(name))?.toInt() ?: throw JSONException("$name is no number")
    fun getLong(name: String): Long = number(get(name))?.toLong() ?: throw JSONException("$name is no number")
    fun getDouble(name: String): Double = number(get(name))?.toDouble() ?: throw JSONException("$name is no number")
    fun getBoolean(name: String): Boolean = truth(get(name)) ?: throw JSONException("$name is no boolean")
    fun getJSONArray(name: String) = map[name] as? JSONArray ?: throw JSONException("$name is no array")
    fun getJSONObject(name: String) = map[name] as? JSONObject ?: throw JSONException("$name is no object")
    fun optString(name: String, other: String = ""): String = map[name]?.toString() ?: other
    fun optInt(name: String, other: Int = 0): Int = number(map[name])?.toInt() ?: other
    fun optLong(name: String, other: Long = 0): Long = number(map[name])?.toLong() ?: other
    fun optDouble(name: String, other: Double = Double.NaN): Double = number(map[name])?.toDouble() ?: other
    fun optBoolean(name: String, other: Boolean = false): Boolean = truth(map[name]) ?: other
    fun optJSONArray(name: String) = map[name] as? JSONArray
    fun optJSONObject(name: String) = map[name] as? JSONObject
    override fun toString() = buildString { write(this@JSONObject) }

    companion object {
        val NULL = object { override fun toString() = "null" }
        fun quote(text: String?) = buildString { write(text.orEmpty()) }
    }
}

class JSONArray() {
    internal val list = ArrayList<Any?>()

    constructor(text: String?) : this() {
        val parsed = Parser(text ?: throw JSONException("null")).whole() as? JSONArray ?: throw JSONException("not an array")
        list.addAll(parsed.list)
    }

    constructor(values: Collection<*>) : this() { list.addAll(values) }

    fun put(value: Any?): JSONArray = apply { list += value }
    fun length() = list.size
    fun opt(index: Int): Any? = list.getOrNull(index)
    fun isNull(index: Int) = opt(index).let { it == null || it === JSONObject.NULL }
    fun get(index: Int): Any = opt(index) ?: throw JSONException("no $index")
    fun getString(index: Int): String = get(index).toString()
    fun getInt(index: Int): Int = number(get(index))?.toInt() ?: throw JSONException("$index is no number")
    fun getLong(index: Int): Long = number(get(index))?.toLong() ?: throw JSONException("$index is no number")
    fun getDouble(index: Int): Double = number(get(index))?.toDouble() ?: throw JSONException("$index is no number")
    fun getJSONObject(index: Int) = opt(index) as? JSONObject ?: throw JSONException("$index is no object")
    fun getJSONArray(index: Int) = opt(index) as? JSONArray ?: throw JSONException("$index is no array")
    fun optString(index: Int, other: String = ""): String = opt(index)?.toString() ?: other
    fun optInt(index: Int, other: Int = 0): Int = number(opt(index))?.toInt() ?: other
    fun optJSONObject(index: Int) = opt(index) as? JSONObject
    fun optJSONArray(index: Int) = opt(index) as? JSONArray
    override fun toString() = buildString { write(this@JSONArray) }
}

private fun number(value: Any?): Number? = value as? Number ?: (value as? String)?.toDoubleOrNull()
private fun truth(value: Any?): Boolean? = value as? Boolean ?: (value as? String)?.lowercase()?.toBooleanStrictOrNull()

private fun StringBuilder.write(value: Any?) {
    when (value) {
        null, JSONObject.NULL -> append("null")
        is JSONObject -> {
            append('{')
            value.map.entries.forEachIndexed { i, (name, inner) -> if (i > 0) append(','); write(name); append(':'); write(inner) }
            append('}')
        }
        is JSONArray -> { append('['); value.list.forEachIndexed { i, inner -> if (i > 0) append(','); write(inner) }; append(']') }
        is Collection<*> -> write(JSONArray(value))
        is Boolean -> append(value.toString())
        is Double -> append(if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString())
        is Float -> append(value.toString())
        is Number -> append(value.toString())
        else -> {
            append('"')
            for (c in value.toString()) when (c) {
                '"', '\\' -> append('\\').append(c)
                '/' -> append("\\/")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ' || c == '\u2028' || c == '\u2029') append("\\u").append(c.code.toString(16).padStart(4, '0')) else append(c)
            }
            append('"')
        }
    }
}

private class Parser(private val text: String) {
    private var at = 0

    fun whole(): Any? = value()

    private fun fail(): Nothing = throw JSONException("bad JSON at $at")
    private fun next(): Char { skip(); return if (at < text.length) text[at] else fail() }
    private fun skip() { while (at < text.length && (text[at].isWhitespace() || text[at] == '\uFEFF')) at++ }

    private fun value(): Any? = when (next()) {
        '{' -> JSONObject().also { result ->
            at++
            if (next() == '}') { at++; return@also }
            while (true) {
                if (next() != '"') fail()
                val name = string()
                if (next() != ':') fail()
                at++
                result.map[name] = value() ?: JSONObject.NULL
                when (next()) { ',' -> at++; '}' -> { at++; break }; else -> fail() }
            }
        }
        '[' -> JSONArray().also { result ->
            at++
            if (next() == ']') { at++; return@also }
            while (true) {
                result.list += value() ?: JSONObject.NULL
                when (next()) { ',' -> at++; ']' -> { at++; break }; else -> fail() }
            }
        }
        '"' -> string()
        else -> {
            val start = at
            while (at < text.length && text[at] !in ",]}: \n\r\t") at++
            when (val word = text.substring(start, at)) {
                "true" -> true
                "false" -> false
                "null" -> null
                else -> word.toIntOrNull() ?: word.toLongOrNull() ?: word.toDoubleOrNull() ?: fail()
            }
        }
    }

    private fun string(): String {
        at++
        val out = StringBuilder()
        while (true) {
            if (at >= text.length) fail()
            when (val c = text[at++]) {
                '"' -> return out.toString()
                '\\' -> when (val code = text.getOrNull(at++) ?: fail()) {
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000C')
                    'u' -> {
                        if (at + 4 > text.length) fail()
                        out.append((text.substring(at, at + 4).toIntOrNull(16) ?: fail()).toChar())
                        at += 4
                    }
                    else -> out.append(code)
                }
                else -> out.append(c)
            }
        }
    }
}
