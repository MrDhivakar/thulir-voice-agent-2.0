package online.dhiva404.thulirai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.data.OwnerLock

/** Shown instead of the app while an owner PIN is set and not entered. */
@Composable
fun PinGate(onOpen: () -> Unit) {
    val context = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    Surface(color = Ink, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(32.dp).systemBarsPadding(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("THULIR", style = MaterialTheme.typography.headlineLarge, color = Sprout)
            Spacer(Modifier.height(8.dp))
            Text("Enter your THULIR PIN", color = Mist)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(12) }, singleLine = true, label = { Text("PIN") },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            Spacer(Modifier.height(12.dp))
            Button({
                when (val r = OwnerLock.verify(context, pin)) {
                    OwnerLock.Result.Ok -> onOpen()
                    is OwnerLock.Result.Wrong -> message = "Wrong PIN. ${r.left} tries left before a wait."
                    is OwnerLock.Result.Locked -> message = "Too many tries. Wait ${r.seconds}s."
                }
                pin = ""
            }, enabled = pin.length >= 4) { Text("Unlock THULIR") }
            if (message.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(message, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun field(label: String, value: String, set: (String) -> Unit) {
    OutlinedTextField(value, { set(it.filter(Char::isDigit).take(12)) }, singleLine = true, label = { Text(label) }, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
}

@Composable
fun OwnerPinSection(app: App) {
    val context = LocalContext.current
    var has by remember { mutableStateOf(OwnerLock.hasPin(context)) }
    var pin by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var minutes by remember { mutableIntStateOf(OwnerLock.minutes(context)) }
    Section("Owner PIN") {
        Text(if (has) "A THULIR PIN is set." else "No THULIR PIN. Anyone who opens your unlocked phone can use THULIR.")
        Hint("With a PIN, opening THULIR needs it, and voice commands that call, message, read notifications or unlock ask you to enter it in the app first. This is separate from your phone lock and cannot tell whose voice is speaking.")
        if (!has) {
            field("New PIN (4-12 digits)", pin) { pin = it }
            field("Repeat PIN", pin2) { pin2 = it }
            Button({
                if (pin.length < 4) message = "Use at least 4 digits." else if (pin != pin2) message = "The PINs do not match."
                else { OwnerLock.setPin(context, pin); has = true; message = "PIN set."; pin = ""; pin2 = "" }
            }) { Text("Set PIN") }
        } else {
            Text("Stay unlocked for $minutes minutes")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 15, 60).forEach { m -> FilterChip(minutes == m, { minutes = m; OwnerLock.setMinutes(context, m) }, { Text("$m min") }) }
            }
            Button({ OwnerLock.lockNow(); message = "Locked." }) { Text("Lock THULIR now") }
            field("Current PIN (to remove it)", pin) { pin = it }
            OutlinedButton({
                if (OwnerLock.removePin(context, pin)) { has = false; message = "PIN removed." } else message = "Wrong PIN."
                pin = ""
            }) { Text("Remove PIN") }
        }
        if (message.isNotBlank()) Text(message, color = Amber)
    }
}
