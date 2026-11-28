package br.com.mangaverse.editorindependente

/** Pure EDL checks shared by the UI and unit tests. This exporter intentionally accepts video clips only. */
internal object TimelineExportPlan {
    private val videoExtensions = setOf("mp4", "m4v", "mov", "webm", "3gp", "mkv")

    fun selectionError(clips: List<TimelineClip>): String? {
        if (clips.isEmpty()) return "Adicione ao menos um vídeo à timeline antes de exportar."
        if (clips.any { !isVideo(it) }) {
            return "A exportação sequencial aceita apenas vídeos; remova imagens ou outros itens da timeline."
        }
        return null
    }

    fun isVideo(clip: TimelineClip): Boolean =
        clip.mimeType.startsWith("video/", ignoreCase = true) ||
            videoExtensions.any { clip.name.endsWith(".$it", ignoreCase = true) }
}
