package fr.obole.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoinFacesTest {
    @Test
    fun `photo originale Numista deduite de la vignette`() {
        assertEquals(
            "https://en.numista.com/catalogue/photos/belgique/612b5a2015a697.68208411-original.jpg",
            originalPhoto("https://en.numista.com/catalogue/photos/belgique/612b5a2015a697.68208411-180.jpg"),
        )
    }

    @Test
    fun `URL d'une autre forme, pas d'original`() {
        assertNull(originalPhoto("https://example.org/photo.jpg"))
        assertNull(originalPhoto("https://x/a-180.jpg.png"))
    }
}
