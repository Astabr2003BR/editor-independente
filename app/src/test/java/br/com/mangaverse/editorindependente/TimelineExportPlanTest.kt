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
}
