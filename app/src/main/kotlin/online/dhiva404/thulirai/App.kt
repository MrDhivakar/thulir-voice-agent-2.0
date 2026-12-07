package online.dhiva404.thulirai

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import online.dhiva404.thulirai.ai.AiEngine
import online.dhiva404.thulirai.automation.Assistant
import online.dhiva404.thulirai.data.AppDatabase
import online.dhiva404.thulirai.data.SettingsStore
import online.dhiva404.thulirai.voice.Speaker

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val db by lazy { AppDatabase.create(this) }
    val settings by lazy { SettingsStore(this, scope) }
    val speaker by lazy { Speaker(this) }
    val ai by lazy { AiEngine(this) }
    val assistant by lazy { Assistant(this) }

    /** True while an activity is on screen; decides whether other apps can be launched directly. */
    @Volatile var visible = false

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        listOf(
            NotificationChannel(CHANNEL_SERVICE, "Listening status", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(CHANNEL_ALERTS, "Reminders and calls", NotificationManager.IMPORTANCE_HIGH),
        ).forEach(nm::createNotificationChannel)
        settings.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The model is by far the largest allocation; give it back under pressure.
        if (level >= TRIM_MEMORY_BACKGROUND || level == TRIM_MEMORY_RUNNING_CRITICAL) ai.unload()
    }

    companion object {
        const val CHANNEL_SERVICE = "service"
        const val CHANNEL_ALERTS = "alerts"
    }
}
