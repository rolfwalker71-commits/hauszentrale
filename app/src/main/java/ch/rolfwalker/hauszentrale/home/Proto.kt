package ch.rolfwalker.hauszentrale.home

import java.io.ByteArrayOutputStream
import java.util.Base64

/** Just enough protobuf to read and write the robot's messages (varints and nested messages). */
class ProtoReader(private val b: ByteArray, private var pos: Int = 0, private val end: Int = b.size) {
    /** field number → list of values: Long for varints, ProtoReader for length-delimited. */
    fun fields(): Map<Int, List<Any>> {
        val out = mutableMapOf<Int, MutableList<Any>>()
        while (pos < end) {
            val key = varint()
            val field = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> out.getOrPut(field) { mutableListOf() }.add(varint())
                1 -> { pos += 8 }
                2 -> {
                    val len = varint().toInt()
                    out.getOrPut(field) { mutableListOf() }.add(ProtoReader(b, pos, pos + len))
                    pos += len
                }
                5 -> { pos += 4 }
                else -> return out // unknown wire type: stop instead of misreading
            }
        }
        return out
    }

    fun bytes(): ByteArray = b.copyOfRange(pos, end)

    /** A packed repeated varint field. */
    fun packed(): List<Long> { val r = ProtoReader(b, pos, end); val l = mutableListOf<Long>(); while (r.pos < r.end) l += r.varint(); return l }

    private fun varint(): Long {
        var shift = 0; var result = 0L
        while (pos < end) {
            val v = b[pos++].toInt() and 0xFF
            result = result or ((v and 0x7F).toLong() shl shift)
            if (v and 0x80 == 0) break
            shift += 7
        }
        return result
    }

    companion object {
        /** DPS values are base64 of a length-prefixed message. */
        fun fromDps(value: String, lengthPrefixed: Boolean = true): ProtoReader? = runCatching {
            val raw = Base64.getDecoder().decode(value)
            if (!lengthPrefixed) return@runCatching ProtoReader(raw)
            val r = ProtoReader(raw)
            val len = r.varint().toInt()
            ProtoReader(raw, r.pos, (r.pos + len).coerceAtMost(raw.size))
        }.getOrNull()
    }
}

fun Map<Int, List<Any>>.int(f: Int): Long? = this[f]?.firstOrNull() as? Long
fun Map<Int, List<Any>>.msg(f: Int): Map<Int, List<Any>>? = (this[f]?.firstOrNull() as? ProtoReader)?.fields()

class ProtoWriter {
    private val out = ByteArrayOutputStream()
    fun varint(field: Int, v: Long) = apply { raw((field.toLong() shl 3)); raw(v) }
    fun bool(field: Int, v: Boolean) = varint(field, if (v) 1 else 0)
    fun msg(field: Int, m: ProtoWriter) = apply { val b = m.bytes(); raw((field.toLong() shl 3) or 2); raw(b.size.toLong()); out.write(b) }
    fun bytes(): ByteArray = out.toByteArray()
    /** Base64 of the length-prefixed message, as the robot expects it in a DPS value. */
    fun dps(): String { val b = bytes(); val w = ProtoWriter(); w.raw(b.size.toLong()); w.out.write(b); return Base64.getEncoder().encodeToString(w.bytes()) }
    private fun raw(v: Long) { var n = v; while (n >= 0x80) { out.write(((n and 0x7F) or 0x80).toInt()); n = n ushr 7 }; out.write(n.toInt()) }
}
