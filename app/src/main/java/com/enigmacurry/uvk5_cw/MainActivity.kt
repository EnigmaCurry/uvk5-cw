package com.enigmacurry.uvk5_cw

import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private lateinit var radio: UsbRadio

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        radio = UsbRadio(this).also { it.open() }
        val store = Store(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFFB74D), onPrimary = Color(0xFF2B1A00))) {
                Surface(Modifier.fillMaxSize()) { Screen(radio, store) }
            }
            LaunchedEffect(radio.sending) {
                val on = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                if (radio.sending) window.addFlags(on) else window.clearFlags(on)
            }
        }
    }

    override fun onStart() { super.onStart(); radio.connect() }

    /** Nothing goes on the air while its Stop button is out of sight. */
    override fun onStop() { radio.stop(); super.onStop() }

    override fun onDestroy() { radio.close(); super.onDestroy() }
}

private val RED = Color(0xFFD32F2F)
private val WARN = Color(0xFFFFCC80)

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun Screen(radio: UsbRadio, store: Store) {
    var call by remember { mutableStateOf(store.call) }
    var dx by remember { mutableStateOf("") }
    var rst by remember { mutableStateOf("599") }
    var text by remember { mutableStateOf("") }
    var wpm by remember { mutableIntStateOf(store.wpm) }
    var messages by remember { mutableStateOf(store.messages) }
    var removing by remember { mutableStateOf<String?>(null) }
    var log by remember { mutableStateOf(listOf<String>()) }
    var note by remember { mutableStateOf<Outcome?>(null) }
    var id by remember { mutableStateOf(IdClock()) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var ends by remember { mutableLongStateOf(0L) }
    var length by remember { mutableLongStateOf(1L) }
    LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); delay(200) } }

    val ready = Morse.prepare(text, call, dx, rst)
    val parts = (ready as? Morse.Ready)?.let { Morse.parts(it.text, wpm) } ?: emptyList()
    val caps = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false)

    fun send() {
        val sent = (ready as? Morse.Ready)?.text ?: return
        val pieces = parts
        val speed = wpm
        var keyed = 0
        note = null
        radio.send(pieces, speed, onPart = { i ->
            keyed = i + 1
            length = pieces.drop(i).sumOf { Morse.millis(it, speed) }
            ends = SystemClock.elapsedRealtime() + length
        }) { outcome ->
            note = outcome
            // only a message that went out whole is sure to have had the callsign in it
            if (keyed > 0) id = id.sent(outcome == Outcome.SENT && Morse.identifies(sent, call), SystemClock.elapsedRealtime())
            val time = SimpleDateFormat("HH:mm", Locale.US).format(Date())
            if (keyed > 0) log = (listOf("$time  $sent" + if (outcome == Outcome.SENT) "" else "  [${outcome.name.lowercase().replace('_', ' ')}]") + log).take(50)
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
        Text(
            (if (radio.state == UsbRadio.State.READY) "● " else "○ ") + radio.state.text,
            Modifier.fillMaxWidth().clickable { radio.connect(again = true) }.padding(vertical = 8.dp),
            color = if (radio.state == UsbRadio.State.READY) Color(0xFF81C784) else WARN,
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(call, { call = it.uppercase().trim(); store.call = call }, Modifier.weight(1.2f), label = { Text("My call") }, singleLine = true, keyboardOptions = caps)
                OutlinedTextField(dx, { dx = it.uppercase().trim() }, Modifier.weight(1.2f), label = { Text("Their call") }, singleLine = true, keyboardOptions = caps)
                OutlinedTextField(rst, { rst = it.trim() }, Modifier.weight(.8f), label = { Text("RST") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            OutlinedTextField(
                text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Message") }, minLines = 2, keyboardOptions = caps,
                supportingText = {
                    when (ready) {
                        is Morse.Bad -> Text(if (text.isBlank()) "Type, or tap a saved message. {CALL} {DX} {RST} <AR> <BT> <KN> <SK> <AS>" else ready.why)
                        is Morse.Ready -> Text("${(parts.sumOf { Morse.millis(it, wpm) } + 500) / 1000} s" +
                            (if (parts.size > 1) ", in ${parts.size} parts" else "") +
                            (if (call.isNotBlank() && !Morse.identifies(ready.text, call)) ", without your callsign" else ""))
                    }
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ text = "" }, enabled = text.isNotEmpty()) { Text("Clear") }
                val line = text.trim().replace(Regex("\\s+"), " ")
                TextButton({ messages = messages + line; store.messages = messages }, enabled = line.isNotEmpty() && line !in messages) { Text("Save message") }
            }
            Text("$wpm WPM")
            Slider(wpm.toFloat(), { wpm = it.roundToInt() }, valueRange = 5f..40f, enabled = !radio.sending, onValueChangeFinished = { store.wpm = wpm })
            Text("Saved messages: tap to load, hold to remove", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in messages) Surface(
                    Modifier.combinedClickable(onLongClick = { removing = m }) { text = m },
                    color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small,
                ) { Text(m, Modifier.padding(horizontal = 12.dp, vertical = 12.dp), fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
            }
            if (log.isNotEmpty()) Text("Sent", style = MaterialTheme.typography.labelMedium)
            for (l in log) Text(l, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        }
        id.left(now)?.let { left ->
            Text(
                if (left > 0) "Callsign due within %d:%02d, and before you finish".format(left / 60_000, left / 1000 % 60) else "YOUR CALLSIGN IS DUE NOW",
                Modifier.padding(top = 6.dp), color = if (left > 120_000) Color.Unspecified else WARN,
            )
        }
        note?.let { if (it != Outcome.SENT) Text(it.message, Modifier.padding(top = 6.dp), color = if (it == Outcome.LOST) Color(0xFFFF8A80) else WARN, fontWeight = FontWeight.Bold) }
        if (radio.sending) LinearProgressIndicator({ (1f - (ends - now).toFloat() / length).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 8.dp))
        else Text("In CW and CWF, Send transmits. In CWN it sounds in the radio only.", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium)
        // Stop never turns into Send: pressing it twice must not transmit again
        Row(Modifier.padding(top = 8.dp).height(84.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(::send, Modifier.weight(1f).fillMaxHeight(), enabled = !radio.sending && radio.state == UsbRadio.State.READY && parts.isNotEmpty()) { Text("SEND", fontSize = 22.sp) }
            Button({ radio.stop() }, Modifier.weight(1.6f).fillMaxHeight(), enabled = radio.sending, colors = ButtonDefaults.buttonColors(containerColor = RED, contentColor = Color.White)) { Text("STOP", fontSize = 30.sp, fontWeight = FontWeight.Bold) }
        }
    }
    removing?.let { m ->
        AlertDialog({ removing = null }, title = { Text("Remove this message?") }, text = { Text(m) },
            confirmButton = { TextButton({ messages = messages - m; store.messages = messages; removing = null }) { Text("Remove") } },
            dismissButton = { TextButton({ removing = null }) { Text("Keep") } })
    }
}
