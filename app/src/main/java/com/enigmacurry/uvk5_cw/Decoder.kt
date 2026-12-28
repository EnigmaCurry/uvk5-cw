package com.enigmacurry.uvk5_cw

import org.json.JSONObject

/** The CW decoder in native/ (code-smore's). Use a handle from one thread at a time. */
object Decoder {
    init { System.loadLibrary("cw_receive") }

    /** [rate] in Hz, a multiple of 3200. */
    @JvmStatic external fun open(rate: Int): Long
    @JvmStatic external fun push(handle: Long, pcm: ShortArray, count: Int): String
    /** Returns the last of the copy. */
    @JvmStatic external fun close(handle: Long): String
}

/** What one piece of sound brought. */
data class Copy(
    val text: String, val guess: String, val end: Boolean, val signal: Boolean,
    val level: Float, val wpm: Int?, val tone: Int?, val rst: String?,
) {
    companion object {
        fun parse(json: String): Copy = JSONObject(json).run {
            Copy(
                getString("text"), getString("guess"), getBoolean("end"), getBoolean("signal"), getDouble("level").toFloat(),
                if (isNull("wpm")) null else getInt("wpm"), if (isNull("tone")) null else getDouble("tone").toInt(),
                if (isNull("rst")) null else getString("rst"),
            )
        }
    }
}

/** What has been received: a line for each transmission, and a guess at what comes next, which may still change. */
data class Transcript(val lines: List<Line> = emptyList(), val open: Boolean = false, val guess: String = "") {
    data class Line(val time: String, val text: String)

    fun add(copy: Copy, time: String): Transcript {
        var lines = lines
        var open = open
        if (open && copy.text.isNotEmpty()) lines = lines.dropLast(1) + lines.last().let { it.copy(text = it.text + copy.text) }
        else if (copy.text.isNotBlank()) { lines = (lines + Line(time, copy.text.trimStart())).takeLast(MAX); open = true }
        return Transcript(lines, open && !copy.end, if (copy.end) "" else copy.guess)
    }

    private companion object { const val MAX = 200 }
}
