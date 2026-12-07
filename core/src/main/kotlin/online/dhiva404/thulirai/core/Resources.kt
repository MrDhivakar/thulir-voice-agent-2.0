package online.dhiva404.thulirai.core

data class LoadPlan(val contextTokens: Int, val threads: Int)

object MemoryPlanner {
    private const val MB = 1024L * 1024
    private const val HEADROOM = 350 * MB

    /** Null means loading now would likely get the app killed. */
    fun plan(totalRam: Long, availableRam: Long, modelBytes: Long, cores: Int): LoadPlan? {
        val ctx = when {
            totalRam >= 7000 * MB -> 4096
            totalRam >= 5000 * MB -> 3072
            else -> 2048
        }
        // Weights are memory mapped; the KV cache and compute buffers are not.
        val needed = modelBytes + ctx * (MB / 8) + HEADROOM
        if (needed > totalRam * 3 / 4) return null
        if (availableRam < needed * 3 / 4) return null
        return LoadPlan(ctx, (cores / 2).coerceIn(2, 4))
    }

    fun isGguf(header: ByteArray): Boolean =
        header.size >= 4 && String(header, 0, 4, Charsets.US_ASCII) == "GGUF"
}
