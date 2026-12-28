package com.enigmacurry.uvk5_cw

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Copies CW from the USB adapter's sound, or from the phone's microphone if there is no adapter.
 * It never plays anything: sound sent to a Digirig Lite can key the radio. State is for the UI thread.
 */
class Listener(context: Context) {
    var listening by mutableStateOf(false); private set
    /** What it listens to, or why it stopped. */
    var note by mutableStateOf(""); private set
    var transcript by mutableStateOf(Transcript()); private set
    var level by mutableFloatStateOf(-100f); private set
    var signal by mutableStateOf(false); private set
    /** Speed, pitch and report of the signal, as far as known. */
    var about by mutableStateOf(""); private set

    private val audio = context.getSystemService(AudioManager::class.java)
    private val ui = Handler(Looper.getMainLooper())
    private var run: Run? = null

    fun clear() { transcript = Transcript() }

    /** The caller has the permission to record. */
    fun start() {
        if (listening) return
        val usb = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type in USB }
        val record = try { open(usb) } catch (_: Exception) { null }
        if (record == null) { note = "Android would not let the app record"; return }
        listening = true
        note = if (usb != null) "Listening to ${usb.productName}" else "No USB sound adapter: listening with the phone's microphone"
        run = Run(record, usb).also { it.begin() }
    }

    fun stop(why: String = "") {
        run?.stopping = true
        run = null
        listening = false; signal = false; level = -100f; about = ""
        note = why
    }

    @SuppressLint("MissingPermission")
    private fun open(usb: AudioDeviceInfo?): AudioRecord? {
        // without the noise reduction and gain control meant for voices
        val raw = audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val mono = AudioFormat.CHANNEL_IN_MONO
        val bits = AudioFormat.ENCODING_PCM_16BIT
        val buffer = maxOf(AudioRecord.getMinBufferSize(RATE, mono, bits), RATE * 2)     // a second
        val record = AudioRecord(if (raw) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, mono, bits, buffer)
        if (record.state == AudioRecord.STATE_INITIALIZED && (usb == null || record.setPreferredDevice(usb))) {
            record.startRecording()
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) return record
        }
        record.release()
        return null
    }

    /** From one press of Listen to its Stop. One thread takes in the sound, so that none is lost while the other decodes. */
    private inner class Run(val record: AudioRecord, val usb: AudioDeviceInfo?) {
        @Volatile var stopping = false
        private val pieces = LinkedBlockingQueue<ShortArray>()

        fun begin() {
            thread(name = "record") { record() }
            thread(name = "decode") { decode() }
        }

        private fun fail(why: String) {
            stopping = true
            ui.post { if (run === this) stop(why) }
        }

        private fun record() {
            var n = 0
            while (!stopping) {
                val piece = ShortArray(PIECE)
                val got = record.read(piece, 0, PIECE)
                if (got < 0) { fail("The sound stopped (error $got)"); break }
                pieces += if (got == PIECE) piece else piece.copyOf(got)
                // unplugged, Android goes on with the phone's microphone: not what was asked for
                if (usb != null && ++n % 5 == 0 && record.routedDevice.let { it != null && it.id != usb.id }) {
                    fail("The USB sound adapter is gone, or Android does not let the app listen to it")
                }
                if (pieces.size > 300) fail("This phone is too slow to decode")
            }
            try { record.stop() } catch (_: IllegalStateException) {}
            record.release()
        }

        private fun decode() {
            var handle = 0L
            try {
                handle = Decoder.open(RATE)
                while (!stopping) {
                    val first = pieces.poll(200, TimeUnit.MILLISECONDS) ?: continue
                    // all that has come in: when behind, larger pieces take less work
                    val all = mutableListOf(first).also { pieces.drainTo(it) }
                    val pcm = ShortArray(all.sumOf { it.size })
                    all.fold(0) { at, p -> p.copyInto(pcm, at); at + p.size }
                    show(Copy.parse(Decoder.push(handle, pcm, pcm.size)))
                }
            } catch (e: IllegalStateException) {
                fail("The decoder failed: ${e.message}")
            } catch (e: UnsatisfiedLinkError) {
                fail("The decoder does not run on this phone")
            } finally {
                if (handle != 0L) try { show(Copy.parse(Decoder.close(handle)), last = true) } catch (_: IllegalStateException) {}
            }
        }

        private fun show(copy: Copy, last: Boolean = false) {
            val time = SimpleDateFormat("HH:mm", Locale.US).format(Date())
            ui.post {
                transcript = transcript.add(copy, time)
                if (last || run !== this) return@post
                level = copy.level
                signal = copy.signal
                about = listOfNotNull(copy.wpm?.let { "$it WPM" }, copy.tone?.let { "$it Hz" }, copy.rst?.let { "RST $it" }).joinToString("  ")
            }
        }
    }

    private companion object {
        const val RATE = 48000
        const val PIECE = RATE / 10
        val USB = setOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY)
    }
}
