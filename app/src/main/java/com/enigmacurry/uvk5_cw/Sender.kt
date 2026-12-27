package com.enigmacurry.uvk5_cw

import java.io.IOException

/** The cable: a serial port at 38400 baud. */
interface Link {
    fun write(bytes: ByteArray)
    /** What has come in, waiting up to [millis] for it; empty if nothing. */
    fun read(millis: Int): ByteArray
}

enum class Outcome(val message: String) {
    SENT("Sent"),
    STOPPED("Stopped"),
    REFUSED("The radio refused: select CW, CWF or CWN, on a frequency it may transmit on"),
    NO_ANSWER("No answer: is the plug fully in, and the radio on its main screen?"),
    LOST("LOST THE RADIO WHILE SENDING. If its red light is on, press EXIT on the radio."),
}

/**
 * One message at a time, on a thread that may wait. [arm] when the user presses
 * Send, before [send] is queued; [stop] then counts from any thread, at any moment.
 */
class Sender(private val link: Link, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    @Volatile private var stopping = false

    fun arm() { stopping = false }

    fun stop() { stopping = true }

    fun probe(): Boolean = try {
        drain()
        link.write(Protocol.probe())
        await(1000, Protocol.Reader()) != null
    } catch (_: IOException) { false }

    /** [onPart] is told the part being keyed, once the radio has taken it. */
    fun send(parts: List<String>, wpm: Int, onPart: (Int) -> Unit = {}): Outcome {
        for ((i, part) in parts.withIndex()) {
            if (stopping) return Outcome.STOPPED
            val reader = Protocol.Reader()
            try {
                drain()
                link.write(Protocol.text(part, wpm))
            } catch (_: IOException) { return if (i == 0) Outcome.NO_ANSWER else Outcome.LOST }
            try {
                when (await(1500, reader)) {
                    Protocol.Status.TAKEN -> onPart(i)
                    Protocol.Status.REFUSED -> return Outcome.REFUSED
                    // it may have taken it and only the answer be lost: stop it, whatever it does
                    else -> return if (halt(reader)) Outcome.STOPPED else Outcome.NO_ANSWER
                }
                when (awaitEnd(Morse.millis(part, wpm) * 11 / 10 + 5000, reader)) {
                    Protocol.Status.DONE -> Unit
                    Protocol.Status.STOPPED -> return Outcome.STOPPED
                    Protocol.Status.REFUSED -> return Outcome.REFUSED
                    else -> return if (halt(reader)) Outcome.STOPPED else Outcome.LOST
                }
            } catch (_: IOException) { return Outcome.LOST }
        }
        return Outcome.SENT
    }

    private fun drain() { repeat(20) { if (link.read(5).isEmpty()) return } }

    private var waiting = ArrayDeque<Protocol.Status>()

    private fun next(millis: Int, reader: Protocol.Reader): Protocol.Status? {
        if (waiting.isEmpty()) waiting.addAll(reader.add(link.read(millis)))
        return waiting.removeFirstOrNull()
    }

    private fun await(millis: Long, reader: Protocol.Reader): Protocol.Status? {
        waiting.clear()
        val end = clock() + millis
        while (clock() < end) next(50, reader)?.let { return it }
        return null
    }

    private fun awaitEnd(millis: Long, reader: Protocol.Reader): Protocol.Status? {
        val end = clock() + millis
        while (clock() < end) {
            if (stopping) return if (halt(reader)) Protocol.Status.STOPPED else null
            next(50, reader)?.let { if (it != Protocol.Status.TAKEN) return it }
        }
        return null
    }

    /** Say stop until the radio says that it has ended. */
    private fun halt(reader: Protocol.Reader): Boolean {
        repeat(8) {
            link.write(Protocol.stop())
            val end = clock() + 400
            while (clock() < end) {
                val s = next(50, reader)
                if (s != null && s != Protocol.Status.TAKEN) return true
            }
        }
        return false
    }
}
