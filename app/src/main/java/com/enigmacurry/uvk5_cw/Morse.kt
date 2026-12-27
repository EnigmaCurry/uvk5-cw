package com.enigmacurry.uvk5_cw

/** Text as the radio can send it. */
object Morse {
    private val CODE = mapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.", 'G' to "--.",
        'H' to "....", 'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.",
        'O' to "---", 'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-", 'U' to "..-",
        'V' to "...-", 'W' to ".--", 'X' to "-..-", 'Y' to "-.--", 'Z' to "--..",
        '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-", '5' to ".....",
        '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.", '0' to "-----",
        '.' to ".-.-.-", ',' to "--..--", '?' to "..--..", '"' to ".-..-.", '!' to "-.-.--", '/' to "-..-.",
        '(' to "-.--.", ')' to "-.--.-", ':' to "---...", ';' to "-.-.-.", '=' to "-...-", '+' to ".-.-.",
        '-' to "-....-", '_' to "..--.-", '\'' to ".----.", '@' to ".--.-.",
        // the firmware's own signs for prosigns
        '#' to ".-.-.", '~' to "-...-", '[' to ".-...", ']' to "...-.-", '^' to "-.--.",
    )
    private val PROSIGNS = mapOf("<AR>" to "#", "<BT>" to "~", "<AS>" to "[", "<SK>" to "]", "<KN>" to "^")

    /** What to give the radio, or an error to show. */
    sealed interface Result
    data class Ready(val text: String) : Result
    data class Bad(val why: String) : Result

    /** {CALL}, {DX} and {RST} filled in, prosigns such as <SK> made one sign, one space between words. */
    fun prepare(text: String, call: String, dx: String, rst: String): Result {
        var s = text.uppercase()
        for ((name, value, what) in listOf(
            Triple("{CALL}", call, "your callsign"), Triple("{DX}", dx, "their callsign"), Triple("{RST}", rst, "the report"),
        )) {
            if (name in s && value.isBlank()) return Bad("Fill in $what first")
            s = s.replace(name, value.trim().uppercase())
        }
        // the signs that stand for prosigns are not for typing
        val typed = PROSIGNS.keys.fold(s) { a, p -> a.replace(p, " ") }
        val bad = typed.filter { !it.isWhitespace() && (it !in CODE || it in "#~[]^") }.toSet()
        if (bad.isNotEmpty()) return Bad("No Morse for: " + bad.joinToString(" "))
        for ((k, v) in PROSIGNS) s = s.replace(k, v)
        s = s.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return if (s.isEmpty()) Bad("Nothing to send") else Ready(s)
    }

    fun units(text: String): Int = text.fold(0) { n, c ->
        n + if (c == ' ') 4 else CODE.getValue(c).let { m -> m.count { it == '.' } + 3 * m.count { it == '-' } + m.length - 1 + 3 }
    }

    fun millis(text: String, wpm: Int): Long = units(text) * 1200L / wpm

    /**
     * The radio takes 64 characters and stops after 60 seconds: cut at the
     * spaces. A later part begins with its space, so that the words stay apart.
     */
    fun parts(text: String, wpm: Int, maxChars: Int = Protocol.MAX_CHARS, maxMillis: Long = 50_000): List<String> {
        fun fits(s: String) = s.length <= maxChars && millis(s, wpm) <= maxMillis
        val out = mutableListOf<String>()
        var part = ""
        for ((i, word) in text.split(' ').withIndex()) {
            val piece = if (i == 0) word else " $word"
            if (fits(part + piece)) { part += piece; continue }
            if (part.isNotEmpty()) out += part
            part = ""
            for (c in piece) {          // a word may itself be too long
                if (part.isNotEmpty() && !fits(part + c)) { out += part; part = "" }
                part += c
            }
        }
        if (part.isNotEmpty()) out += part
        return out
    }

    /** Is this callsign in the text, as a word (or before a /P)? */
    fun identifies(text: String, call: String): Boolean =
        call.isNotBlank() && text.split(' ').any { it == call.uppercase() || it.startsWith(call.uppercase() + "/") }
}
