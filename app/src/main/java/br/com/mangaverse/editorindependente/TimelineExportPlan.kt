package br.com.mangaverse.editorindependente

internal enum class TimelineMediaKind { VIDEO, IMAGE, AUDIO }

/** Pure EDL checks: timeline order is retained and at least one visual item is needed for an MP4. */
internal object TimelineExportPlan {
    private val videoExtensions = setOf("mp4", "m4v", "mov", "webm", "3gp", "mkv")
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif")
    private val audioExtensions = setOf("m4a", "m4b", "aac", "mp3", "wav", "ogg", "flac", "amr", "opus")

    fun selectionError(clips: List<TimelineClip>): String? {
        if (clips.isEmpty()) return "Adicione vídeos, imagens ou áudio à timeline antes de exportar."
        if (clips.any { kindOf(it) == null }) return "Tipo de mídia não reconhecido; use vídeo, imagem ou áudio compatível com o Android."
        if (clips.none { kindOf(it) == TimelineMediaKind.VIDEO || kindOf(it) == TimelineMediaKind.IMAGE }) {
            return "Inclua ao menos um vídeo ou uma imagem; áudio sozinho não gera imagem no MP4."
        }
        return null
    }

    fun kindOf(clip: TimelineClip): TimelineMediaKind? {
        // SAF providers can expose an audio-only MP4 with a .mp4 name. Trust an explicit
        // media type before falling back to the display-name suffix, or it is mistaken
        // for a visual clip and can bypass the "at least one visual item" check.
        val declaredMimeType = clip.mimeType.trim().substringBefore(;).trim()
        when {
            declaredMimeType.startsWith("video/", ignoreCase = true) -> return TimelineMediaKind.VIDEO
            declaredMimeType.startsWith("image/", ignoreCase = true) -> return TimelineMediaKind.IMAGE
            declaredMimeType.startsWith("audio/", ignoreCase = true) -> return TimelineMediaKind.AUDIO
        }

        return when {
            hasExtension(clip.name, videoExtensions) -> TimelineMediaKind.VIDEO
            hasExtension(clip.name, imageExtensions) -> TimelineMediaKind.IMAGE
            hasExtension(clip.name, audioExtensions) -> TimelineMediaKind.AUDIO
            else -> null
        }
    }

    fun isVideo(clip: TimelineClip): Boolean = kindOf(clip) == TimelineMediaKind.VIDEO

    /** A SAF content URI may have no useful filename suffix, so preserve its concrete image MIME type. */
    fun imageMimeType(clip: TimelineClip): String? {
        if (kindOf(clip) != TimelineMediaKind.IMAGE) return null
        val declared = clip.mimeType.trim().substringBefore(;).trim().lowercase()
        if (declared.startsWith("image/") && declared != "image/*") return declared
        return when (clip.name.substringAfterLast(., "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "gif" -> "image/gif"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            else -> null
        }
    }

    private fun hasExtension(name: String, extensions: Set<String>): Boolean =
        extensions.any { name.endsWith(".$it", ignoreCase = true) }
}
