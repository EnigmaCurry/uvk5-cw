package com.enigmacurry.uvk5_cw

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
private fun ready(t: String, call: String = "N0CALL", dx: String = "W1AW", rst: String = "599") = (Morse.prepare(t, call, dx, rst) as Morse.Ready).text

/** As the firmware behaves, on a clock of its own: reading makes time pass. */
private class FakeRadio(var mode: String = "CW") : Link {
    var now = 0L; val texts = mutableListOf<String>(); var stops = 0
    var endsAt: Long? = null; var deaf = false; var ignoresStop = false; var loseTaken = false; var unplugAt = Long.MAX_VALUE
    private val out = ArrayDeque<ByteArray>()
    private fun reply(s: Protocol.Status) { out += Protocol.frame(Protocol.REPLY, byteArrayOf(s.ordinal.toByte(), 0, 0, 0)) }
    override fun write(bytes: ByteArray) {
        if (now >= unplugAt) throw IOException()
        if (deaf) return
        val p = decode(bytes)
        when ((p[0].toInt() and 0xff) or (p[1].toInt() shl 8)) {
            Protocol.TEXT -> {
                if (endsAt != null) return
                val t = String(p, 5, p.size - 5)
                if (t.isEmpty() || mode == "FM") { reply(Protocol.Status.REFUSED); return }
                texts += t; endsAt = now + Morse.millis(t, p[4].toInt())
                if (!loseTaken) reply(Protocol.Status.TAKEN)
            }
            Protocol.STOP -> { stops++; if (endsAt != null && !ignoresStop) { endsAt = null; reply(Protocol.Status.STOPPED) } }
        }
    }
    override fun read(millis: Int): ByteArray {
        if (now >= unplugAt) throw IOException()
        out.removeFirstOrNull()?.let { return it }
        now += millis
        endsAt?.let { if (now >= it) { endsAt = null; reply(Protocol.Status.DONE) } }
        return ByteArray(0)
    }
    private fun decode(f: ByteArray): ByteArray {
        val key = "166c14e62e910d402135d5401303e980".chunked(2).map { it.toInt(16) }
        val n = f[2].toInt() and 0xff
        assertEquals(n + 8, f.size)
        return ByteArray(n) { (f[4 + it].toInt() xor key[it % 16]).toByte() }
    }
}

class CwTest {
    // made by utils/cwsend.py of the firmware, which the radio has answered
    @Test fun framesAreThoseOfCwsend() {
        assertEquals(VECTOR_TEXT, hex(Protocol.text("TEST", 15)))
        assertEquals(VECTOR_STOP, hex(Protocol.stop()))
    }

    @Test fun readerFindsRepliesInPiecesAndNoise() {
        val r = Protocol.Reader()
        val f = Protocol.frame(Protocol.REPLY, byteArrayOf(1, 0, 0, 0))
        val got = mutableListOf<Protocol.Status>()
        for (b in byteArrayOf(0, 0xab.toByte(), 7) + f + byteArrayOf(0xab.toByte(), 0xcd.toByte(), 0xff.toByte(), 0xff.toByte()) + f) got += r.add(byteArrayOf(b))
        assertEquals(listOf(Protocol.Status.DONE, Protocol.Status.DONE), got)
    }

    @Test fun prepares() {
        assertEquals("CQ DE N0CALL ]", ready(" cq  de {call} <sk>\n"))
        assertEquals("W1AW UR 599 ~ HW? ^", ready("{DX} UR {RST} <BT> HW? <KN>"))
        assertTrue(Morse.prepare("DE {CALL}", "", "", "") is Morse.Bad)
        assertTrue(Morse.prepare("  ", "N0CALL", "", "") is Morse.Bad)
        for (s in listOf("A%B", "ÄB", "A#B", "<XX>", "\$5")) assertTrue(s, Morse.prepare(s, "N0CALL", "", "") is Morse.Bad)
    }

    @Test fun timing() {
        assertEquals(50, Morse.units("PARIS "))     // the word that defines WPM
        assertEquals(60_000L, Morse.millis("PARIS ".repeat(20), 20))
    }

    @Test fun partsFitTheRadioAndLoseNothing() {
        for (wpm in listOf(5, 12, 20, 40)) for (t in listOf("E", "THE QUICK BROWN FOX ".repeat(12).trim(), "0".repeat(150), "A " + "5".repeat(90) + " B")) {
            val p = Morse.parts(t, wpm)
            assertEquals(t, p.joinToString(""))
            assertTrue(p.all { it.length in 1..64 && Morse.millis(it, wpm) <= 50_000 })
        }
        assertEquals(listOf("AB CD", " EF"), Morse.parts("AB CD EF", 20, maxChars = 5))
    }

    @Test fun identifies() {
        assertTrue(Morse.identifies("CQ DE N0CALL K", "n0call")); assertTrue(Morse.identifies("DE N0CALL/P", "N0CALL"))
        assertFalse(Morse.identifies("DE N0CALLX", "N0CALL")); assertFalse(Morse.identifies("CQ", ""))
    }

    @Test fun callsignClock() {
        var c = IdClock(); assertNull(c.left(5))
        c = c.sent(false, 1000); assertEquals(IdClock.LIMIT - 1000, c.left(2000))
        c = c.sent(false, 9000); assertEquals(IdClock.LIMIT - 9000, c.left(10_000))
        c = c.sent(true, 20_000); assertNull(c.left(30_000))
        c = c.sent(false, 60_000); assertEquals(IdClock.LIMIT - 40_000, c.left(60_000))      // counted from the last callsign
        c = IdClock(lastId = 0).sent(false, 3 * IdClock.LIMIT); assertEquals(0L, c.left(3 * IdClock.LIMIT))
    }

    private fun sender(r: FakeRadio) = Sender(r) { r.now }

    @Test fun sendsAllParts() {
        val r = FakeRadio(); val seen = mutableListOf<Int>()
        assertEquals(Outcome.SENT, sender(r).send(listOf("CQ CQ", " DE N0CALL"), 20) { seen += it })
        assertEquals(listOf("CQ CQ", " DE N0CALL"), r.texts); assertEquals(listOf(0, 1), seen)
    }

    @Test fun probeSendsNothing() {
        for (m in listOf("CW", "FM")) { val r = FakeRadio(m); assertTrue(sender(r).probe()); assertEquals(0, r.texts.size) }
        assertFalse(sender(FakeRadio().apply { deaf = true }).probe())
    }

    @Test fun refusedAndSilent() {
        assertEquals(Outcome.REFUSED, sender(FakeRadio("FM")).send(listOf("E"), 20))
        assertEquals(Outcome.NO_ANSWER, sender(FakeRadio().apply { deaf = true }).send(listOf("E"), 20))
    }

    @Test fun stopEndsItAndNoMorePartsGo() {
        val r = FakeRadio(); val s = sender(r); s.arm()
        assertEquals(Outcome.STOPPED, s.send(listOf("TTTTTTTT", " MORE"), 5) { s.stop() })
        assertEquals(1, r.texts.size); assertNull(r.endsAt); assertTrue(r.now < 500)
    }

    @Test fun stopBeforeItBeginsSendsNothing() {
        val r = FakeRadio(); val s = sender(r); s.arm(); s.stop()
        assertEquals(Outcome.STOPPED, s.send(listOf("E"), 20)); assertEquals(0, r.texts.size)
    }

    @Test fun aLostAnswerStillStopsTheRadio() {
        val r = FakeRadio().apply { loseTaken = true }
        assertEquals(Outcome.STOPPED, sender(r).send(listOf("0".repeat(60)), 20)); assertNull(r.endsAt)
    }

    @Test fun tellsWhenItCannotStopTheRadio() {
        val r = FakeRadio().apply { ignoresStop = true }; val s = sender(r)
        assertEquals(Outcome.LOST, s.send(listOf("0".repeat(60)), 5) { s.stop() }); assertTrue(r.stops > 5)
        assertEquals(Outcome.LOST, sender(FakeRadio().apply { unplugAt = 2000 }).send(listOf("0".repeat(40)), 20))
    }
}

private const val VECTOR_TEXT = "abcd0900066a11e621c54813755412dcba"
private const val VECTOR_STOP = "abcd0400076a14e69d4edcba"
