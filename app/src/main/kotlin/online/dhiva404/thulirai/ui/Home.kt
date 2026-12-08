package online.dhiva404.thulirai.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.ai.ModelState
import online.dhiva404.thulirai.automation.Phase
import online.dhiva404.thulirai.service.AssistantService

@Composable
fun HomeScreen(app: App, open: (Screen) -> Unit) {
    val context = LocalContext.current
    val state by app.assistant.state.collectAsStateWithLifecycle()
    val model by app.ai.state.collectAsStateWithLifecycle()
    val background by AssistantService.running.collectAsStateWithLifecycle()
    val top by remember { app.db.dao().topCommands() }.collectAsStateWithLifecycle(emptyList())
    var typed by remember { mutableStateOf("") }
    var afterGrant by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true) afterGrant?.invoke()
    }
    fun withMic(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            afterGrant = action
            permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
        }
    }
    fun send() {
        app.assistant.submitText(typed)
        typed = ""
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        AssistChip(
            onClick = { open(Screen.API) },
            label = {
                Text(
                    when (val m = model) {
                        is ModelState.Ready -> "Local model ready"
                        is ModelState.Loading -> "Loading model ${(m.progress * 100).toInt()}%"
                        is ModelState.Failed -> m.reason
                        ModelState.Unloaded -> if (app.settings.value.onlineEnabled) "AI: online service" else if (app.ai.models().isEmpty()) "No AI: commands only" else "Model idle"
                    },
                    maxLines = 1,
                )
            },
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)) {
            items(state.session.asReversed()) { turn -> Bubble(turn.fromUser, turn.text) }
            if (state.session.isEmpty()) item {
                Text(
                    "Vanakkam.\nSay \"flashlight on pannu\"",
                    Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge, color = Mist,
                )
            }
        }
        state.awaitingConfirmation?.let { prompt ->
            Section("Waiting for your approval") {
                Text(prompt)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ app.assistant.submitText("yes") }) { Text("Yes, do it") }
                    OutlinedButton({ app.assistant.submitText("no") }) { Text("Cancel") }
                }
            }
        }
        // The orb shrinks away while approval is shown so small screens stay usable.
        if (state.awaitingConfirmation == null) {
            Text(
                state.partial.ifEmpty { if (background) "Background listening is on" else state.phase.name.lowercase() },
                color = Mist, maxLines = 2,
            )
            Waveform(state.phase, state.level)
            MicOrb(state.phase, state.level) {
                if (state.phase == Phase.IDLE) withMic { app.assistant.startVoice() } else app.assistant.stopVoice()
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val labels = mapOf(
                "flashlight" to "flashlight on", "device_status" to "battery status",
                "read_notifications" to "read notifications", "open_camera" to "open camera",
            )
            val quick = (top.mapNotNull { labels[it.command] } + labels.values + "summarize notifications").distinct()
            quick.forEach { command -> SuggestionChip({ app.assistant.submitText(command) }, { Text(command) }) }
            SuggestionChip(
                { if (background) AssistantService.stop(context) else withMic { AssistantService.start(context) } },
                { Text(if (background) "stop background mode" else "start background mode") },
            )
        }
        OutlinedTextField(
            typed, { typed = it },
            Modifier.fillMaxWidth().padding(bottom = 8.dp),
            placeholder = { Text("Type in Tamil, Tanglish or English") },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            trailingIcon = { IconButton({ send() }) { Icon(Icons.AutoMirrored.Filled.Send, "Send") } },
        )
    }
}

@Composable
fun Bubble(fromUser: Boolean, text: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            color = if (fromUser) MaterialTheme.colorScheme.primaryContainer else Panel,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.widthIn(max = 300.dp),
        ) { Text(text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
    }
}

@Composable
fun HubScreen(open: (Screen) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(Screen.API, Screen.SETTINGS, Screen.AI_CALLS, Screen.AI_CALL_SETTINGS, Screen.COMPAT, Screen.PERMISSIONS, Screen.CALLS, Screen.MESSAGES, Screen.MEMORY, Screen.PRIVACY, Screen.ABOUT)
            .forEach { screen ->
                Card(onClick = { open(screen) }, modifier = Modifier.fillMaxWidth()) {
                    Text(screen.title, Modifier.padding(20.dp), style = MaterialTheme.typography.titleMedium)
                }
            }
    }
}
