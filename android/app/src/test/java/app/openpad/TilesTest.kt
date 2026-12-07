package app.openpad

import app.openpad.data.*
import org.junit.Assert.*
import org.junit.Test

class TilesTest {
    @Test fun `missing or junk gives the default`() {
        assertEquals(DEFAULT_TILES, parseTiles(null))
        assertEquals(DEFAULT_TILES, parseTiles(""))
        assertEquals(DEFAULT_TILES, parseTiles("NOPE,ALSO_NOPE"))
    }

    @Test fun `keeps order, drops unknown and duplicates, caps the count`() {
        assertEquals(listOf(Tile.CLOCK, Tile.SPEED), parseTiles("CLOCK,BOGUS,SPEED,CLOCK"))
        assertEquals(MAX_TILES, parseTiles(Tile.entries.joinToString(",") { it.name }).size)
    }
}
