package app.zappwerk.core

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream

/** The small part of the protobuf wire format that the Android TV remote protocol needs. */
internal class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun varint(field: Int, value: Int) = apply {
        raw(field.toLong() shl 3)
        raw(value.toLong())
    }

    fun bytes(field: Int, value: ByteArray) = apply {
        raw((field.toLong() shl 3) or 2)
        raw(value.size.toLong())
        out.write(value)
    }

    fun string(field: Int, value: String) = bytes(field, value.toByteArray())
    fun message(field: Int, build: ProtoWriter.() -> Unit) = bytes(field, ProtoWriter().apply(build).toByteArray())

    private fun raw(value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    fun toByteArray(): ByteArray = out.toByteArray()

    fun delimited(): ByteArray {
        val body = toByteArray()
        return ProtoWriter().apply { raw(body.size.toLong()) }.toByteArray() + body
    }
}

internal class ProtoReader(data: ByteArray) {
    private val varints = HashMap<Int, Long>()
    private val blobs = HashMap<Int, ByteArray>()

    init {
        val input = data.inputStream()
        while (input.available() > 0) {
            val tag = readVarint(input)
            val field = (tag ushr 3).toInt()
            when ((tag and 7).toInt()) {
                0 -> varints[field] = readVarint(input)
                1 -> input.readFully(8)
                2 -> blobs[field] = input.readFully(readVarint(input).toInt())
                5 -> input.readFully(4)
                else -> throw java.io.IOException("Bad protobuf")
            }
        }
    }

    fun has(field: Int) = field in blobs || field in varints
    fun int(field: Int): Int = varints[field]?.toInt() ?: 0
    fun string(field: Int): String = blobs[field]?.decodeToString() ?: ""
    fun message(field: Int): ProtoReader? = blobs[field]?.let(::ProtoReader)

    companion object {
        private const val MAX_MESSAGE = 1 shl 20

        fun readVarint(input: InputStream): Long {
            var result = 0L
            var shift = 0
            while (shift < 64) {
                val b = input.read()
                if (b < 0) throw EOFException()
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            throw java.io.IOException("Varint too long")
        }

        fun readDelimited(input: InputStream): ProtoReader =
            ProtoReader(input.readFully(readVarint(input).toInt()))

        private fun InputStream.readFully(size: Int): ByteArray {
            if (size !in 0..MAX_MESSAGE) throw java.io.IOException("Bad message size $size")
            val buf = ByteArray(size)
            var pos = 0
            while (pos < size) {
                val n = read(buf, pos, size - pos)
                if (n < 0) throw EOFException()
                pos += n
            }
            return buf
        }
    }
}
