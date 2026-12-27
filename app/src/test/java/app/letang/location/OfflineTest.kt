package app.letang.location

import org.junit.Assert.*
import org.junit.Test

class OfflineTest {
    @Test
    fun coordinatesAcceptLocalSeparatorsWithoutSwappingAxes() {
        for (pair in listOf("31.2,121.4", " 31.2， 121.4 ", "31.2 121.4", "31.2；121.4")) {
            assertEquals(Geo(31.2, 121.4), parsePair(pair))
        }
        assertEquals(Geo(-90.0, 180.0), parsePair("-90, 180"))
        for (bad in listOf("121.4,31.2", "NaN,1", "3,Infinity", "3,4,5", "上海", "0,181")) {
            assertNull(parsePair(bad))
        }
    }

    @Test
    fun offlineCatalogProvidesPairedMapAndPoiFiles() {
        assertEquals(34, regions.size)
        assertEquals(34, regions.map { it.key }.distinct().size)
        for (region in regions) {
            for (ext in listOf("map", "poi")) {
                assertTrue(region.megabytes(ext) > 0)
                for (mirror in listOf(false, true)) {
                    val url = region.url(ext, mirror)
                    assertTrue(url.startsWith("https://"))
                    assertTrue(url.contains("/${ext}s/v5/asia/"))
                    assertTrue(url.endsWith("/${region.key}.$ext"))
                    assertEquals(region.key != "taiwan", url.contains("/asia/china/"))
                }
            }
        }
    }

    @Test
    fun pendingDownloadsCannotSpendTheSameSpaceTwice() {
        val free = 65L * 1024 * 1024
        assertTrue(hasRoom(free, 28.0, 0.0))
        assertFalse(hasRoom(free, 36.0, 28.0))
        assertFalse(hasRoom(0L, 2.3, 0.0))
        assertFalse(hasRoom(44L * 1024 * 1024, 28.0, 0.0))
    }

    @Test
    fun timeAndPaceUseTheCorrectUnits() {
        assertEquals("00:59", elapsed(59999L))
        assertEquals("1:01:01", elapsed(3661000L))
        assertEquals("05:33 /公里", pace(3.0))
        assertEquals("—", pace(0.0))
    }
}
