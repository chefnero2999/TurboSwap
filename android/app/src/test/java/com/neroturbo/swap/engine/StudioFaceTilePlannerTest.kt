package com.neroturbo.swap.engine
import org.junit.Assert.*
import org.junit.Test
class StudioFaceTilePlannerTest {
    @Test fun tilesCoverWholeImageAndOverlap() {
        val tiles = StudioFaceTilePlanner.tiles(1280, 720)
        assertEquals(4, tiles.size)
        for (t in tiles) {
            assertTrue(t.left >= 0 && t.top >= 0 && t.left + t.width <= 1280 && t.top + t.height <= 720)
        }
        assertTrue(tiles[0].left + tiles[0].width > tiles[1].left)
        assertTrue(tiles[0].top + tiles[0].height > tiles[2].top)
        assertTrue(StudioFaceTilePlanner.tiles(100, 100).isEmpty())
    }
    @Test fun deduplicatesOnlyOverlappingBoxes() {
        assertTrue(StudioFaceTilePlanner.sameFace(floatArrayOf(.1f,.1f,.4f,.4f), floatArrayOf(.11f,.11f,.41f,.41f)))
        assertFalse(StudioFaceTilePlanner.sameFace(floatArrayOf(.1f,.1f,.4f,.4f), floatArrayOf(.6f,.1f,.9f,.4f)))
    }
}
