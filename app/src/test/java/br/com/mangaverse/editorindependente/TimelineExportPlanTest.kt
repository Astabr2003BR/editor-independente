package br.com.mangaverse.editorindependente

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimelineExportPlanTest {
    private fun clip(name: String, mime: String) = TimelineClip("content://media/$name", name, mime)

    @Test fun requiresAtLeastOneClip() {
        assertEquals("Adicione vídeos, imagens ou áudio à timeline antes de exportar.", TimelineExportPlan.selectionError(emptyList()))
    }

    @Test fun acceptsMixedVideoImageAndAudioInInputOrder() {
        val sequence = listOf(
            clip("first.webm", "video/webm"),
            clip("still.jpg", "image/jpeg"),
            clip("song.m4a", "audio/mp4")
        )
        assertNull(TimelineExportPlan.selectionError(sequence))
        assertEquals(listOf(TimelineMediaKind.VIDEO, TimelineMediaKind.IMAGE, TimelineMediaKind.AUDIO), sequence.map { TimelineExportPlan.kindOf(it) })
    }

    @Test fun acceptsImageOnlyButRequiresVisualOutput() {
        assertNull(TimelineExportPlan.selectionError(listOf(clip("cover.png", "image/png"))))
        assertEquals("Inclua ao menos um vídeo ou uma imagem; áudio sozinho não gera imagem no MP4.",
            TimelineExportPlan.selectionError(listOf(clip("music.mp3", "audio/mpeg"))))
    }

    @Test fun rejectsUnknownTypesAndRecognizesCommonExtensions() {
        assertEquals("Tipo de mídia não reconhecido; use vídeo, imagem ou áudio compatível com o Android.",
            TimelineExportPlan.selectionError(listOf(clip("mystery.bin", "application/octet-stream"))))
        assertEquals(TimelineMediaKind.VIDEO, TimelineExportPlan.kindOf(clip("take.mov", "application/octet-stream")))
        assertEquals(TimelineMediaKind.AUDIO, TimelineExportPlan.kindOf(clip("voice.wav", "application/octet-stream")))
    }

    @Test fun explicitMimeTypeWinsOverConflictingDisplayNameExtension() {
        val audioOnlyMp4 = clip("voice.mp4", "audio/mp4")
        assertEquals(TimelineMediaKind.AUDIO, TimelineExportPlan.kindOf(audioOnlyMp4))
        assertEquals("Inclua ao menos um vídeo ou uma imagem; áudio sozinho não gera imagem no MP4.",
            TimelineExportPlan.selectionError(listOf(audioOnlyMp4)))
        val typedImage = clip("photo.mp4", "image/jpeg; charset=binary")
        assertEquals(TimelineMediaKind.IMAGE, TimelineExportPlan.kindOf(typedImage))
        assertEquals("image/jpeg", TimelineExportPlan.imageMimeType(typedImage))
        assertEquals(TimelineMediaKind.VIDEO, TimelineExportPlan.kindOf(clip("clip.jpg", "video/mp4")))
    }

    @Test fun resolvesConcreteImageMimeTypeForOpaqueSafUris() {
        assertEquals("image/jpeg", TimelineExportPlan.imageMimeType(clip("photo.jpg", "application/octet-stream")))
        assertEquals("image/png", TimelineExportPlan.imageMimeType(clip("photo", "image/png")))
        assertEquals("image/webp", TimelineExportPlan.imageMimeType(clip("photo.webp", "image/*")))
        assertEquals(null, TimelineExportPlan.imageMimeType(clip("photo.unknown", "application/octet-stream")))
        assertEquals(null, TimelineExportPlan.imageMimeType(clip("sound.mp3", "audio/mpeg")))
    }
}
