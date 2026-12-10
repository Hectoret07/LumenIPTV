package com.lumeniptv.app.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarRepositoryTest {

    @Test
    fun paginateForCarNeverExceedsHostLimit() {
        val items = (1..25).toList()

        // Strict driving limit = 6 items -> 4 data rows + up to 2 nav rows <= 6
        val p0 = CarRepository.paginateForCar(items, page = 0, carLimit = 6)
        assertEquals(listOf(1, 2, 3, 4), p0.slice)
        assertEquals(0, p0.startIndex)
        assertFalse(p0.hasPrev)
        assertTrue(p0.hasNext)

        val p1 = CarRepository.paginateForCar(items, page = 1, carLimit = 6)
        assertEquals(listOf(5, 6, 7, 8), p1.slice)
        assertEquals(4, p1.startIndex)
        assertTrue(p1.hasPrev)
        assertTrue(p1.hasNext)

        val last = CarRepository.paginateForCar(items, page = 99, carLimit = 6)
        assertEquals(listOf(25), last.slice)
        assertEquals(24, last.startIndex)
        assertTrue(last.hasPrev)
        assertFalse(last.hasNext)
    }

    @Test
    fun paginateForCarReturnsAllWhenWithinLimit() {
        val items = listOf("A", "B", "C")
        val p = CarRepository.paginateForCar(items, page = 0, carLimit = 6)
        assertEquals(items, p.slice)
        assertFalse(p.hasPrev)
        assertFalse(p.hasNext)
    }
}
