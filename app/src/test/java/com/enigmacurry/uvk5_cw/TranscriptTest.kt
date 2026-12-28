package com.enigmacurry.uvk5_cw

import org.junit.Assert.*
import org.junit.Test

class TranscriptTest {
    private fun copy(text: String = "", guess: String = "", end: Boolean = false) = Copy(text, guess, end, true, -20f, 20, 700, "599")

    @Test fun `a transmission is a line`() {
        var t = Transcript().add(copy(guess = "CQ"), "10:00")
        assertEquals(Transcript(guess = "CQ"), t)
        t = t.add(copy(" CQ D", "E"), "10:00").add(copy("E AI7XP"), "10:01").add(copy(end = true, guess = "E"), "10:01")
        assertEquals(listOf(Transcript.Line("10:00", "CQ DE AI7XP")), t.lines)
        assertEquals("", t.guess)
        t = t.add(copy(" "), "10:02").add(copy("K", end = true), "10:03").add(copy("73"), "10:04")
        assertEquals(listOf("CQ DE AI7XP", "K", "73"), t.lines.map { it.text })
        assertEquals("10:03", t.lines[1].time)
    }

    @Test fun `the oldest lines go`() {
        val t = (1..250).fold(Transcript()) { t, i -> t.add(copy("$i", end = true), "10:00") }
        assertEquals(200, t.lines.size)
        assertEquals("250", t.lines.last().text)
    }

    @Test fun `what the decoder says`() {
        val c = Copy.parse("""{"text":"CQ","guess":"","end":false,"signal":true,"level":-20.5,"wpm":20,"tone":699.8,"rst":"599"}""")
        assertEquals(Copy("CQ", "", false, true, -20.5f, 20, 699, "599"), c)
        val quiet = Copy.parse("""{"text":"","guess":"","end":true,"signal":false,"level":-100.0,"wpm":null,"tone":null,"rst":null}""")
        assertEquals(listOf(null, null, null), listOf(quiet.wpm, quiet.tone, quiet.rst))
    }
}
