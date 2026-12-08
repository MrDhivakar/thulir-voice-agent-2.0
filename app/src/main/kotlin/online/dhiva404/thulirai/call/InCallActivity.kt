package online.dhiva404.thulirai.call

import android.os.Build
import android.os.Bundle
import android.app.KeyguardManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import online.dhiva404.thulirai.core.call.Role
import online.dhiva404.thulirai.ui.Amber
import online.dhiva404.thulirai.ui.Hint
import online.dhiva404.thulirai.ui.Ink
import online.dhiva404.thulirai.ui.Jade
import online.dhiva404.thulirai.ui.Mist
import online.dhiva404.thulirai.ui.Panel
import online.dhiva404.thulirai.ui.Sprout
import online.dhiva404.thulirai.ui.ThulirTheme

/** The phone screen for every call, because THULIR is the default phone app: answer, decline, AI controls. */
class InCallActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        setContent { ThulirTheme { InCallScreen { finish() } } }
    }
}

@Composable
private fun InCallScreen(close: () -> Unit) {
    val ui by CallSessions.ui.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var instruction by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    LaunchedEffect(ui.active, ui.state) { if (!ui.active && ui.state == "Ended" && ui.note.isBlank()) close() }
    val seconds = if (ui.startedAt > 0 && ui.active) (now - ui.startedAt) / 1000 else 0

    Surface(color = Ink, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(20.dp).systemBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(ui.name.ifBlank { ui.number.ifBlank { "No call" } }, style = MaterialTheme.typography.headlineMedium, color = Sprout)
            if (ui.name.isNotBlank()) Hint(ui.number)
            Text(buildString {
                append(ui.state); if (seconds > 0) append(" - %d:%02d".format(seconds / 60, seconds % 60))
            }, color = Jade)
            if (ui.aiHandling) {
                Surface(color = Panel, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.padding(12.dp)) {
                        Text("THULIR AI is handling this call", color = Amber)
                        Hint("${ui.engine.ifBlank { "starting" }}${ui.connection.takeIf { it.isNotBlank() }?.let { " - $it" } ?: ""}. The other person was told it is an AI.")
                    }
                }
            }
            if (ui.note.isNotBlank()) Text(ui.note, color = Mist, style = MaterialTheme.typography.bodySmall)
            ui.message?.let { m ->
                Surface(color = Panel, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Message taken", color = Sprout)
                        Text("${m.callerName.ifBlank { "Caller" }}: ${m.reason}", color = Mist)
                        if (m.callback.isNotBlank()) Hint("Callback: ${m.callback}")
                    }
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ui.transcript) { l ->
                    val who = when (l.role) { Role.CALLER -> "Caller"; Role.AGENT -> "AI"; Role.OWNER -> "You" }
                    Text("$who: ${l.text}", color = if (l.role == Role.CALLER) Mist else Sprout)
                }
            }
            if (ui.aiHandling && ui.active) {
                OutlinedTextField(instruction, { instruction = it }, label = { Text("Tell the caller (via AI)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ if (instruction.isNotBlank() && CallSessions.tell(instruction.trim())) instruction = "" }, enabled = instruction.isNotBlank()) { Text("Send") }
                    Button({ CallSessions.takeOver() }) { Text("Take over") }
                    Button({ CallSessions.emergencyStop() }, colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Ink)) { Text("Stop AI") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (ui.ringing) {
                    Button({ CallSessions.answer() }) { Text("Answer") }
                    Button({ CallSessions.answerWithAi() }, colors = ButtonDefaults.buttonColors(containerColor = Jade, contentColor = Ink)) { Text("Answer with AI") }
                    OutlinedButton({ CallSessions.decline() }) { Text("Decline") }
                } else if (ui.active) {
                    Button({ CallSessions.hangUp() }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Hang up") }
                } else OutlinedButton(close) { Text("Close") }
            }
        }
    }
}
