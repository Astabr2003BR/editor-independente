package br.com.mangaverse.editorindependente

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimelineExportPlanTest {
    private fun clip(name: String, mime: String = "video/mp4") = TimelineClip("content://media/$name", name, mime)

    @Test fun requiresAtLeastOneClip() {
        assertEquals("Adicione ao menos um vídeo à timeline antes de exportar.", TimelineExportPlan.selectionError(emptyList()))
    }

    @Test fun rejectsImagesAndMixedTimelines() {
        val image = clip("cover.jpg", "image/jpeg")
        assertEquals("A exportação sequencial aceita apenas vídeos; remova imagens ou outros itens da timeline.",
            TimelineExportPlan.selectionError(listOf(clip("a.mp4"), image)))
    }

    @Test fun acceptsVideosByMimeOrKnownExtension() {
        assertNull(TimelineExportPlan.selectionError(listOf(clip("a.mp4"), clip("b", "video/quicktime"))))
        assertEquals("A exportação sequencial aceita apenas vídeos; remova imagens ou outros itens da timeline.",
            TimelineExportPlan.selectionError(listOf(clip("mystery.bin", "application/octet-stream"))))
    }
}
