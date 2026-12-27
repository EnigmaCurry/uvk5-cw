package com.enigmacurry.uvk5_cw

/**
 * What goes over the cable to a UV-K5 with the CW text patch. The same as
 * utils/cwsend.py of the firmware. The radio does the keying.
 *
 * Never send 0x0514 (the usual hello): the radio then refuses to transmit for 6 seconds.
 */
object Protocol {
    const val TEXT = 0x0610
    const val STOP = 0x0611
    const val REPLY = 0x0612
    const val MAX_CHARS = 64
    const val MIN_WPM = 5
    const val MAX_WPM = 50

    enum class Status { TAKEN, DONE, STOPPED, REFUSED }

    private val KEY = intArrayOf(
        0x16, 0x6c, 0x14, 0xe6, 0x2e, 0x91, 0x0d, 0x40, 0x21, 0x35, 0xd5, 0x40, 0x13, 0x03, 0xe9, 0x80,
    )

    private fun scramble(b: ByteArray) = ByteArray(b.size) { (b[it].toInt() xor KEY[it % 16]).toByte() }

    private fun crc(b: ByteArray): Int {
        var c = 0
        for (x in b) {
            c = c xor ((x.toInt() and 0xff) shl 8)
            repeat(8) { c = if (c and 0x8000 != 0) (c shl 1) xor 0x1021 else c shl 1 }
            c = c and 0xffff
        }
        return c
    }

    private fun le(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())

    fun frame(command: Int, data: ByteArray = ByteArray(0)): ByteArray {
        val payload = le(command) + le(data.size) + data
        return byteArrayOf(0xab.toByte(), 0xcd.toByte()) + le(payload.size) +
            scramble(payload + le(crc(payload))) + byteArrayOf(0xdc.toByte(), 0xba.toByte())
    }

    fun text(text: String, wpm: Int): ByteArray {
        require(text.length in 1..MAX_CHARS) { "1 to $MAX_CHARS characters" }
        require(wpm in MIN_WPM..MAX_WPM) { "$MIN_WPM to $MAX_WPM WPM" }
        return frame(TEXT, byteArrayOf(wpm.toByte()) + text.toByteArray(Charsets.US_ASCII))
    }

    /** No text at all: the radio answers REFUSED and does nothing. Is a patched radio there? */
    fun probe(): ByteArray = frame(TEXT, byteArrayOf(0))

    fun stop(): ByteArray = frame(STOP)

    /** Collects bytes from the radio and picks the statuses out. */
    class Reader {
        private var buf = ByteArray(0)

        fun add(bytes: ByteArray): List<Status> {
            buf += bytes
            val out = mutableListOf<Status>()
            while (true) {
                val p = next() ?: return out
                if (p.size >= 5 && at(p, 0) + (at(p, 1) shl 8) == REPLY) {
                    Status.entries.getOrNull(at(p, 4))?.let { out += it }
                }
            }
        }

        private fun at(b: ByteArray, i: Int) = b[i].toInt() and 0xff

        private fun next(): ByteArray? {
            while (true) {
                val i = buf.indices.firstOrNull { at(buf, it) == 0xab && (it + 1 == buf.size || at(buf, it + 1) == 0xcd) }
                buf = if (i == null) ByteArray(0) else buf.copyOfRange(i, buf.size)
                if (buf.size < 4) return null
                val n = at(buf, 2) + (at(buf, 3) shl 8)
                if (n <= 256) {
                    if (buf.size < n + 8) return null
                    if (at(buf, n + 6) == 0xdc && at(buf, n + 7) == 0xba) {
                        val p = scramble(buf.copyOfRange(4, n + 4))
                        buf = buf.copyOfRange(n + 8, buf.size)
                        return p
                    }
                }
                buf = buf.copyOfRange(2, buf.size)
            }
        }
    }
}
