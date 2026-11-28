package br.com.mangaverse.editorindependente

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrimSelectionTest {
    @Test
    fun progressMapsToDurationEndpointsAndMiddle() {
        assertEquals(0L, TrimSelection.toMilliseconds(12_000L, 0))
        assertEquals(6_000L, TrimSelection.toMilliseconds(12_000L, 5_000))
        assertEquals(12_000L, TrimSelection.toMilliseconds(12_000L, 10_000))
    }

    @Test
    fun progressIsClampedToTimeline() {
        assertEquals(0L, TrimSelection.toMilliseconds(12_000L, -20))
        assertEquals(12_000L, TrimSelection.toMilliseconds(12_000L, 10_200))
    }

    @Test
    fun zeroLengthAndRoundedToZeroSelectionsAreRejected() {
        assertFalse(TrimSelection.isValid(12_000L, 400, 400))
        assertFalse(TrimSelection.isValid(1L, 499, 500))
        assertTrue(TrimSelection.isValid(12_000L, 200, 800))
    }
}
