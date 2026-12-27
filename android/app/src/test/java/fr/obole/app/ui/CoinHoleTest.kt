package fr.obole.app.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoinHoleTest {
    private val white = 0xFFFDFDFD.toInt()
    private val gold = 0xFFB8962E.toInt()

    /** Image [size]² : fond blanc, disque doré de rayon [coin], trou blanc de rayon [hole] au centre. */
    private fun coin(size: Int, coin: Int, hole: Int, centre: Int = white): IntArray {
        val c = size / 2
        return IntArray(size * size) { i ->
            val dx = i % size - c
            val dy = i / size - c
            val d2 = dx * dx + dy * dy
            when {
                d2 <= hole * hole -> centre
                d2 <= coin * coin -> gold
                else -> white
            }
        }
    }

    @Test
    fun `trou central rendu transparent, fond et pièce intacts`() {
        val pixels = coin(100, 45, 10)
        assertTrue(clearCentralHole(pixels, 100, 100))
        assertEquals(0, pixels[50 * 100 + 50])
        assertEquals(white, pixels[0])
        assertEquals(gold, pixels[50 * 100 + 80])
    }

    @Test
    fun `pièce sans trou inchangée`() {
        val pixels = coin(100, 45, 10, centre = gold)
        val before = pixels.copyOf()
        assertFalse(clearCentralHole(pixels, 100, 100))
        assertArrayEquals(before, pixels)
    }

    @Test
    fun `blanc relié au bord (pas un trou) inchangé`() {
        val pixels = IntArray(100 * 100) { white }
        assertFalse(clearCentralHole(pixels, 100, 100))
        assertEquals(white, pixels[50 * 100 + 50])
    }

    @Test
    fun `grande zone claire au centre (pièce argentée) inchangée`() {
        val pixels = coin(100, 48, 30)
        assertFalse(clearCentralHole(pixels, 100, 100))
        assertEquals(white, pixels[50 * 100 + 50])
    }
}
