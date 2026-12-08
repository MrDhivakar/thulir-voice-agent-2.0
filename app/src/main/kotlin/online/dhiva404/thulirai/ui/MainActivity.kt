package online.dhiva404.thulirai.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import online.dhiva404.thulirai.App

enum class Screen(val title: String) {
    HOME("THULIR"), HISTORY("History"), HUB("Control"), MODEL("AI model"), SETTINGS("Voice and settings"),
    PERMISSIONS("Permissions"), CALLS("Call assistant"), API("AI connection"), AI_CALLS("AI calls"), AI_CALL_SETTINGS("AI call settings"), COMPAT("Call compatibility"), MESSAGES("WhatsApp and notifications"),
    MEMORY("Memory"), PRIVACY("Privacy"), ABOUT("About")
}

class MainActivity : ComponentActivity() {
    private val app get() = application as App

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ThulirTheme { Root(app) } }
    }

    override fun onStart() {
        super.onStart()
        app.visible = true
    }

    override fun onStop() {
        app.visible = false
        super.onStop()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Root(app: App) {
    var owner by remember { mutableStateOf(online.dhiva404.thulirai.data.OwnerLock.isOwner(app)) }
    LaunchedEffect(Unit) { while (true) { owner = online.dhiva404.thulirai.data.OwnerLock.isOwner(app); kotlinx.coroutines.delay(1000) } }
    if (!owner) PinGate { owner = true } else RootContent(app)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RootContent(app: App) {
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    val tabs = listOf(
        Triple(Screen.HOME, "Assistant", Icons.Filled.Mic),
        Triple(Screen.HISTORY, "History", Icons.Filled.History),
        Triple(Screen.HUB, "Control", Icons.Filled.Dashboard),
    )
    val isTab = tabs.any { it.first == screen }
    BackHandler(screen != Screen.HOME) { screen = if (isTab) Screen.HOME else Screen.HUB }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(screen.title, style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    if (!isTab) IconButton({ screen = Screen.HUB }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
            )
        },
        bottomBar = {
            if (isTab) NavigationBar(containerColor = Panel) {
                tabs.forEach { (target, label, icon) ->
                    NavigationBarItem(screen == target, { screen = target }, { Icon(icon, label) }, label = { Text(label) })
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            when (screen) {
                Screen.HOME -> HomeScreen(app) { screen = it }
                Screen.HISTORY -> HistoryScreen(app)
                Screen.HUB -> HubScreen { screen = it }
                Screen.MODEL -> ModelScreen(app)
                Screen.API -> ApiScreen(app) { screen = it }
                Screen.SETTINGS -> SettingsScreen(app)
                Screen.PERMISSIONS -> PermissionsScreen(app)
                Screen.CALLS -> CallScreen(app)
                Screen.AI_CALLS -> AiCallsScreen(app) { screen = it }
                Screen.AI_CALL_SETTINGS -> AiCallSettingsScreen(app)
                Screen.COMPAT -> CompatScreen(app)
                Screen.MESSAGES -> MessagesScreen(app)
                Screen.MEMORY -> MemoryScreen(app)
                Screen.PRIVACY -> PrivacyScreen(app)
                Screen.ABOUT -> AboutScreen()
            }
        }
    }
}
