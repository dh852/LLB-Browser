package java.nio

class BufferUnderflowException : RuntimeException()
enum class ByteOrder { LITTLE_ENDIAN, BIG_ENDIAN }

class ByteBuffer private constructor(private val data: ByteArray) {
    private var isLittle = false
    private var at = 0
    fun order(order: ByteOrder) = apply { isLittle = order == ByteOrder.LITTLE_ENDIAN }
    fun remaining() = data.size - at
    fun array() = data
    private fun number(from: Int, size: Int): Long {
        if (from < 0 || from + size > data.size) throw BufferUnderflowException()
        var value = 0L
        for (i in 0 until size) value = value shl 8 or (data[if (isLittle) from + size - 1 - i else from + i].toLong() and 0xFF)
        return value
    }
    private fun put(from: Int, size: Int, value: Long) {
        for (i in 0 until size) data[if (isLittle) from + i else from + size - 1 - i] = (value ushr (8 * i)).toByte()
    }
    fun getInt() = getInt(at).also { at += 4 }
    fun getShort() = getShort(at).also { at += 2 }
    fun get(): Byte = number(at, 1).toByte().also { at++ }
    fun getInt(from: Int) = number(from, 4).toInt()
    fun getShort(from: Int) = number(from, 2).toShort()
    fun putInt(value: Int) = apply { put(at, 4, value.toLong()); at += 4 }
    fun putShort(value: Short) = apply { put(at, 2, value.toLong()); at += 2 }
    fun asShortBuffer() = ShortBuffer(this)

    companion object {
        fun wrap(data: ByteArray) = ByteBuffer(data)
        fun allocate(size: Int) = ByteBuffer(ByteArray(size))
    }
}

class ShortBuffer(private val from: ByteBuffer) {
    fun remaining() = from.remaining() / 2
    fun get(to: ShortArray) { for (i in to.indices) to[i] = from.getShort() }
}
