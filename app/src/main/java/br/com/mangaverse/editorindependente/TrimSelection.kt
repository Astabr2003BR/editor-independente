package br.com.mangaverse.editorindependente

/** Maps the two timeline handles to timestamps without depending on Android views. */
internal object TrimSelection {
    const val PROGRESS_RANGE = 10_000

    fun toMilliseconds(durationMs: Long, progress: Int): Long {
        require(durationMs >= 0L) { "A duração não pode ser negativa." }
        return durationMs * progress.coerceIn(0, PROGRESS_RANGE) / PROGRESS_RANGE
    }

    fun isValid(durationMs: Long, startProgress: Int, endProgress: Int): Boolean =
        toMilliseconds(durationMs, endProgress) > toMilliseconds(durationMs, startProgress)
}
