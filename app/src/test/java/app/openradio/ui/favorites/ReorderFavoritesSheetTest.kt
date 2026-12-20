package app.openradio.ui.favorites

import org.junit.Assert.assertEquals
import org.junit.Test

class ReorderFavoritesSheetTest {

    @Test
    fun movingDownAcrossTallerRowKeepsRowUnderFinger() {
        // Dragged row [0..50] moves down past taller target [50..130].
        // After swap: target occupies [0..80], dragged occupies [80..130].
        // Visual top before swap was 0 + 60 = 60 -> new dragOffset must be 60 - 80 = -20.
        val next = adjustedDragOffsetAfterSwap(
            currentOffset = 60f,
            draggedOffset = 0,
            draggedSize = 50,
            targetOffset = 50,
            targetSize = 80,
            movingDown = true,
        )
        assertEquals(-20f, next, 0.01f)
    }

    @Test
    fun movingUpAcrossTallerRowKeepsRowUnderFinger() {
        // Target [0..80], dragged [80..130] moves up.
        // After swap: dragged occupies [0..50].
        // Visual top before swap was 80 + (-50) = 30 -> new dragOffset must be 30 - 0 = 30.
        val next = adjustedDragOffsetAfterSwap(
            currentOffset = -50f,
            draggedOffset = 80,
            draggedSize = 50,
            targetOffset = 0,
            targetSize = 80,
            movingDown = false,
        )
        assertEquals(30f, next, 0.01f)
    }

    @Test
    fun equalHeightSwapMatchesSimpleOffsetDifference() {
        val down = adjustedDragOffsetAfterSwap(
            currentOffset = 55f,
            draggedOffset = 100,
            draggedSize = 60,
            targetOffset = 160,
            targetSize = 60,
            movingDown = true,
        )
        assertEquals(-5f, down, 0.01f)

        val up = adjustedDragOffsetAfterSwap(
            currentOffset = -55f,
            draggedOffset = 160,
            draggedSize = 60,
            targetOffset = 100,
            targetSize = 60,
            movingDown = false,
        )
        assertEquals(5f, up, 0.01f)
    }
}
