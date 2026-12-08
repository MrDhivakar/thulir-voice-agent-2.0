package online.dhiva404.thulirai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.ai.OnlineFallback

private val presets = listOf(
    "OpenAI" to "https://api.openai.com/v1/chat/completions",
    "Gemini" to "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
    "OpenRouter" to "https://openrouter.ai/api/v1/chat/completions",
    "Groq" to "https://api.groq.com/openai/v1/chat/completions",
)

/** Connect any OpenAI-compatible AI service as THULIR's brain. No model download needed. */
@Composable
fun ApiScreen(app: App, open: (Screen) -> Unit) {
    val s by app.settings.flow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var url by remember(s.onlineUrl) { mutableStateOf(s.onlineUrl) }
    var model by remember(s.onlineModel) { mutableStateOf(s.onlineModel) }
    var key by remember { mutableStateOf("") }
    var keySaved by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { keySaved = app.settings.hasApiKey("apiKey") }
    Page {
        Section("Use an AI service instead of a downloaded model") {
            Text("Pick a service, paste its API key and the model name from its website, then Save and Test.")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { (name, u) -> AssistChip({ url = u }, { Text(name) }) }
            }
            OutlinedTextField(url, { url = it }, label = { Text("Chat URL (https://.../chat/completions)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(model, { model = it }, label = { Text("Model name (copy it from the provider)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(key, { key = it }, label = { Text("API key${if (keySaved) " (saved; type to replace)" else ""}") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                visualTransformation = PasswordVisualTransformation())
            Button({
                app.settings.update { it.copy(onlineUrl = url.trim(), onlineModel = model.trim()) }
                if (key.isNotBlank()) { app.settings.setApiKey(key.trim()); keySaved = true; key = "" }
                result = "Saved."
            }) { Text("Save") }
            Button({
                busy = true; result = "Testing..."
                scope.launch {
                    val k = if (key.isNotBlank()) key.trim() else app.settings.apiKey()
                    result = OnlineFallback.test(url.trim(), k, model.trim()).fold({ "Works. The AI said: $it" }, { "Failed: ${it.message}" })
                    busy = false
                }
            }, enabled = !busy) { Text("Test connection") }
            if (result.isNotBlank()) Text(result, color = if (result.startsWith("Failed")) MaterialTheme.colorScheme.error else Jade)
            Toggle("Use this AI service", s.onlineEnabled, "When on, THULIR sends what you say, your last few turns and the memories you saved to this service so it can pick an action. Notifications are never sent. Phone actions still need your yes when they contact people.") { v ->
                app.settings.update { it.copy(onlineEnabled = v) }
            }
        }
        Section("Works without any AI") {
            Text("Flashlight, volume, alarms, reminders, calls, messages, open apps, back/home/recents, scroll, lock screen, screenshot, web search, read notifications and \"unlock\" (wakes the screen and shows your PIN or fingerprint prompt) all work with no AI and no internet.")
        }
        Section("Advanced") {
            Hint("An offline model is optional and only needed for fully offline AI.")
            TextButton({ open(Screen.MODEL) }) { Text("Offline model (advanced)") }
        }
    }
}
