package com.fire17.labapp

/**
 * The Genie Link frame codec, lifted verbatim out of Storage Genie's Link.kt closures so it can be
 * unit-tested. Request = u32 BE length ‖ UTF-8 JSON. Reply = u32 BE length ‖ 0x00 ‖ UTF-8 JSON.
 */
object Frames {
    const val MAX = 1_000_000

    fun header(n: Int): ByteArray = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())

    fun length(h: ByteArray): Int = ((h[0].toInt() and 0xff) shl 24) or ((h[1].toInt() and 0xff) shl 16) or
        ((h[2].toInt() and 0xff) shl 8) or (h[3].toInt() and 0xff)

    /** A json reply frame (type byte 0). */
    fun reply(json: String): ByteArray {
        val payload = byteArrayOf(0) + json.toByteArray(Charsets.UTF_8)
        return header(payload.size) + payload
    }

    /** A request frame, as the Mac side sends it (used by tests). */
    fun request(json: String): ByteArray {
        val b = json.toByteArray(Charsets.UTF_8)
        return header(b.size) + b
    }
}
