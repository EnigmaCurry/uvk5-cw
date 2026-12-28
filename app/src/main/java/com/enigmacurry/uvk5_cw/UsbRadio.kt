package com.enigmacurry.uvk5_cw

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.hoho.android.usbserial.util.SerialInputOutputManager
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

private class UsbLink(val port: UsbSerialPort) : Link, SerialInputOutputManager.Listener {
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var error: Exception? = null
    // a reader that never times out: short reads can lose bytes on Android
    private val io = SerialInputOutputManager(port, this).also { it.start() }

    override fun onNewData(data: ByteArray) { queue += data }
    override fun onRunError(e: Exception) { error = e }

    override fun write(bytes: ByteArray) {
        error?.let { throw IOException(it) }
        port.write(bytes, 500)
    }

    override fun read(millis: Int): ByteArray {
        queue.poll(millis.toLong(), TimeUnit.MILLISECONDS)?.let { return it }
        error?.let { throw IOException(it) }
        return ByteArray(0)
    }

    fun close() {
        io.stop()
        try { port.close() } catch (_: IOException) {}
    }
}

/** The radio at the end of the USB cable. State is for the UI thread; the work has a thread of its own. */
class UsbRadio(private val context: Context) {
    enum class State(val text: String) {
        NO_CABLE("No cable: connect the Digirig or programming cable"),
        AUDIO_ONLY("Receive only: this adapter has sound but no serial port. To send, use a Digirig Mobile, an AIOC or a programming cable"),
        NO_PERMISSION("Android has not allowed this app to use the cable: tap here"),
        CHECKING("Looking for the radio…"),
        NO_RADIO("Cable found, but no answer from a radio with the CW text firmware: tap to try again"),
        READY("Radio connected"),
    }

    var state by mutableStateOf(State.NO_CABLE); private set
    var sending by mutableStateOf(false); private set

    private val usb = context.getSystemService(UsbManager::class.java)
    private val worker = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private var link: UsbLink? = null
    private var device: UsbDevice? = null
    private var sender: Sender? = null
    private var asked: UsbDevice? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                if (device != null && device?.deviceName !in usb.deviceList) disconnect()
                asked = null
            }
            connect()
        }
    }

    fun open() {
        val filter = IntentFilter(PERMISSION).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        connect()
    }

    fun close() {
        context.unregisterReceiver(receiver)
        stop()
        val l = link
        worker.execute { l?.close() }      // after a stop has been said
        worker.shutdown()
    }

    /** [again]: the user asks, so ask Android for permission once more. */
    fun connect(again: Boolean = false) {
        if (sending || state == State.CHECKING) return
        if (link != null) { if (again || state != State.READY) check(); return }
        val driver = UsbSerialProber.getDefaultProber().findAllDrivers(usb).firstOrNull()
        if (driver == null) {
            state = if (usb.deviceList.values.any { it.vendorId == C_MEDIA }) State.AUDIO_ONLY else State.NO_CABLE
            return
        }
        if (!usb.hasPermission(driver.device)) {
            state = State.NO_PERMISSION
            if (again || asked != driver.device) {
                asked = driver.device
                val intent = Intent(PERMISSION).setPackage(context.packageName)
                val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                usb.requestPermission(driver.device, PendingIntent.getBroadcast(context, 0, intent, flags))
            }
            return
        }
        val port = driver.ports[0]
        try {
            port.open(usb.openDevice(driver.device) ?: throw IOException("cannot open"))
            port.setParameters(38400, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            // these key PTT on a Digirig (RTS) and an AIOC (DTR)
            try { port.dtr = false; port.rts = false } catch (_: UnsupportedOperationException) {}
        } catch (_: IOException) {
            try { port.close() } catch (_: IOException) {}
            state = State.NO_RADIO
            return
        }
        device = driver.device
        link = UsbLink(port).also { sender = Sender(it) }
        check()
    }

    private fun check() {
        val s = sender ?: return
        state = State.CHECKING
        worker.execute {
            val found = s.probe()
            ui.post { if (sender === s) state = if (found) State.READY else State.NO_RADIO }
        }
    }

    private fun disconnect() {
        link?.close(); link = null; sender = null; device = null
        state = State.NO_CABLE
    }

    fun send(parts: List<String>, wpm: Int, onPart: (Int) -> Unit, onEnd: (Outcome) -> Unit) {
        val s = sender ?: return
        if (sending) return
        sending = true
        s.arm()
        worker.execute {
            val outcome = s.send(parts, wpm) { ui.post { onPart(it) } }
            ui.post {
                sending = false
                if (outcome == Outcome.NO_ANSWER && sender === s) state = State.NO_RADIO
                onEnd(outcome)
                if (link == null) connect()      // plugged in again meanwhile
            }
        }
    }

    fun stop() { sender?.stop() }

    private companion object {
        const val PERMISSION = "com.enigmacurry.uvk5_cw.USB_PERMISSION"
        const val C_MEDIA = 0x0d8c
    }
}
