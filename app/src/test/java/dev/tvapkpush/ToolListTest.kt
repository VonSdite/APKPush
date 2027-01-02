package dev.tvapkpush

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolListTest {
    @Test fun createsRowsOnlyForRequestedPositions() {
        val rendered = mutableListOf<Int>()
        var opened = -1
        val rows = List(20_000) { it }.toolRows { id ->
            rendered.add(id)
            ToolItem("file-$id", "detail") { opened = id }
        }
        assertEquals(20_000, rows.size)
        assertNull(rows.getOrNull(rows.size))
        assertEquals(emptyList<Int>(), rendered)
        assertEquals("file-19999", rows.last().title)
        rows[42].open()
        assertEquals(listOf(19999, 42), rendered)
        assertEquals(42, opened)
    }
}
