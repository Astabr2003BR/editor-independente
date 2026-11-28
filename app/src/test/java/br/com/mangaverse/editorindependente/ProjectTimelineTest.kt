package br.com.mangaverse.editorindependente

import org.junit.Assert.*
import org.junit.Test

class ProjectTimelineTest {
    private fun clip(id: String) = TimelineClip("content://media/$id", "$id.mp4", "video/mp4")

    @Test fun addsUniqueClipsAndPreservesOrder() {
        val timeline = ProjectTimeline()
        assertTrue(timeline.add(clip("a")))
        assertTrue(timeline.add(clip("b")))
        assertFalse(timeline.add(clip("a")))
        assertEquals(listOf("a.mp4", "b.mp4"), timeline.items.map { it.name })
    }

    @Test fun movesOnlyWithinBounds() {
        val timeline = ProjectTimeline(listOf(clip("a"), clip("b"), clip("c")))
        assertFalse(timeline.move(0, -1))
        assertTrue(timeline.move(0, 1))
        assertEquals(listOf("b.mp4", "a.mp4", "c.mp4"), timeline.items.map { it.name })
        assertTrue(timeline.move(2, -1))
        assertEquals(listOf("b.mp4", "c.mp4", "a.mp4"), timeline.items.map { it.name })
        assertFalse(timeline.move(0, 3))
    }

    @Test fun removesItemsAndReplaceDropsDuplicateUris() {
        val timeline = ProjectTimeline(listOf(clip("a"), clip("b")))
        assertEquals(clip("a"), timeline.remove(0))
        assertNull(timeline.remove(8))
        timeline.replace(listOf(clip("b"), clip("b"), clip("c")))
        assertEquals(listOf("b.mp4", "c.mp4"), timeline.items.map { it.name })
    }
}
