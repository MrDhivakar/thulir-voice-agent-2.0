package online.dhiva404.thulirai.call

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import online.dhiva404.thulirai.ui.Hint
import online.dhiva404.thulirai.ui.Ink
import online.dhiva404.thulirai.ui.Sprout
import online.dhiva404.thulirai.ui.ThulirTheme

/** Minimal dial pad. Required so the system accepts THULIR as the default phone app; also handles tel: links. */
class DialerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = intent?.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart.orEmpty()
        setContent { ThulirTheme { Dialer(initial) } }
    }

    @Composable
    private fun Dialer(initial: String) {
        var number by remember { mutableStateOf(initial) }
        var error by remember { mutableStateOf("") }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) place(number) { error = it } else error = "Phone permission is needed to call." }
        Surface(color = Ink, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(24.dp).systemBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Phone", style = MaterialTheme.typography.headlineMedium, color = Sprout)
                OutlinedTextField(number, { number = it.filter { c -> c.isDigit() || c in "+*#" } }, label = { Text("Number") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button({
                    if (ContextCompat.checkSelfPermission(this@DialerActivity, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) place(number) { error = it }
                    else permission.launch(Manifest.permission.CALL_PHONE)
                }, enabled = number.isNotBlank()) { Text("Call") }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                Hint("This is a normal call that you speak on. To have THULIR AI call someone, use the assistant: \"Thulir, call Arun and ask ...\".")
            }
        }
    }

    private fun place(number: String, fail: (String) -> Unit) {
        runCatching {
            getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), Bundle())
            startActivity(Intent(this, InCallActivity::class.java))
            finish()
        }.onFailure { fail(it.message ?: "Could not place the call") }
    }
}
