package online.dhiva404.thulirai.ai

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import online.dhiva404.thulirai.core.MemoryPlanner
import java.io.File
import java.util.concurrent.Executors

sealed interface ModelState {
    data object Unloaded : ModelState
    data class Loading(val progress: Float) : ModelState
    data class Ready(val name: String, val contextTokens: Int) : ModelState
    data class Failed(val reason: String) : ModelState
}

class AiEngine(private val context: Context) {
    // All native calls except cancel() run on this one thread.
    private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val handle by lazy { LlamaBridge.create() }
    private val mutableState = MutableStateFlow<ModelState>(ModelState.Unloaded)
    val state: StateFlow<ModelState> = mutableState
    private var loadedName: String? = null
    private var idle: Job? = null

    private val modelDir get() = File(context.filesDir, "models").apply { mkdirs() }

    fun models(): List<File> = modelDir.listFiles { f -> f.name.endsWith(".gguf") }?.sortedBy { it.name }.orEmpty()

    /** The chosen model, else the Qwen default if imported, else any imported model. */
    fun resolve(chosen: String): File? {
        val all = models()
        return all.firstOrNull { it.name == chosen }
            ?: all.firstOrNull { it.name.contains("qwen2.5-1.5b", ignoreCase = true) }
            ?: all.firstOrNull()
    }

    suspend fun import(uri: Uri, onProgress: (Float) -> Unit): Result<String> = withContext(Dispatchers.IO) {
        var partial: File? = null
        runCatching {
            var name = "model.gguf"
            var size = 0L
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { size = c.getLong(it) }
                }
            }
            name = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            require(name.endsWith(".gguf", ignoreCase = true)) { "Choose a .gguf file" }
            name = name.dropLast(5) + ".gguf"
            require(modelDir.usableSpace > size + 200_000_000) { "Not enough free storage" }
            val target = File(modelDir, "$name.part").also { partial = it }
            requireNotNull(context.contentResolver.openInputStream(uri)) { "Cannot open file" }.use { input ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 20)
                    var copied = 0L
                    var first = true
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (first) {
                            require(MemoryPlanner.isGguf(buffer.copyOf(minOf(n, 4)))) { "Not a GGUF file" }
                            first = false
                        }
                        out.write(buffer, 0, n)
                        copied += n
                        if (size > 0) onProgress(copied.toFloat() / size)
                    }
                    require(!first) { "Empty file" }
                }
            }
            require(target.renameTo(File(modelDir, name))) { "Could not save model" }
            name
        }.onFailure { partial?.delete() }
    }

    fun delete(file: File) {
        scope.launch {
            if (loadedName == file.name) release()
            file.delete()
        }
    }

    suspend fun ensureLoaded(chosen: String): Boolean = withContext(dispatcher) {
        if (!LlamaBridge.available) return@withContext fail("Native AI library is not available on this device")
        val file = resolve(chosen) ?: return@withContext fail("No model imported")
        if (loadedName == file.name) return@withContext true
        release()
        val am = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        val plan = MemoryPlanner.plan(memory.totalMem, memory.availMem, file.length(), Runtime.getRuntime().availableProcessors())
            ?: return@withContext fail("Not enough free memory for ${file.name}. Close other apps or use a smaller model.")
        mutableState.value = ModelState.Loading(0f)
        val ok = LlamaBridge.load(handle, file.absolutePath.toByteArray(), plan.contextTokens, plan.threads) {
            mutableState.value = ModelState.Loading(it)
        }
        if (!ok) return@withContext fail("Could not load ${file.name}")
        loadedName = file.name
        mutableState.value = ModelState.Ready(file.name, plan.contextTokens)
        scheduleUnload()
        true
    }

    val contextTokens: Int get() = (state.value as? ModelState.Ready)?.contextTokens ?: 2048

    suspend fun generate(chosen: String, prompt: String, grammar: String = "", maxTokens: Int = 220, temperature: Float = 0.3f): String? {
        if (!ensureLoaded(chosen)) return null
        return withContext(dispatcher) {
            if (loadedName == null) return@withContext null
            idle?.cancel()
            val bytes = LlamaBridge.generate(handle, prompt.toByteArray(), grammar.toByteArray(), maxTokens, temperature)
            scheduleUnload()
            bytes?.toString(Charsets.UTF_8)?.trim()
        }
    }

    fun cancel() {
        if (loadedName != null) LlamaBridge.cancel(handle)
    }

    fun unload() {
        cancel()
        scope.launch { release() }
    }

    private fun scheduleUnload() {
        idle?.cancel()
        idle = scope.launch {
            delay(5 * 60_000)
            release()
        }
    }

    private fun release() {
        if (loadedName != null) LlamaBridge.unload(handle)
        loadedName = null
        mutableState.value = ModelState.Unloaded
    }

    private fun fail(reason: String): Boolean {
        mutableState.value = ModelState.Failed(reason)
        return false
    }
}
