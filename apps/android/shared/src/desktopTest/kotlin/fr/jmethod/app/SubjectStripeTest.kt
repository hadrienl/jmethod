package fr.jmethod.app

import fr.jmethod.app.domain.ColorWheel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Liseré d’une seule teinte (#32) : couleur brute si elle se voit sur blanc, foncée sinon. Mêmes valeurs que `ColorWheelTests` sur iOS. */
class SubjectStripeTest {
    @Test fun stripe() {
        assertEquals("#EF4444", ColorWheel.stripe("#ef4444"))
        assertEquals("#000000", ColorWheel.stripe("#000000"))
        for (hex in listOf("#FFFFFF", "#FFFF00", "#94A3B8", "#38BDF8", "illisible")) assertFalse(hex, ColorWheel.needsOutline(ColorWheel.stripe(hex)))
        assertEquals(ColorWheel.stripe("#94A3B8"), ColorWheel.stripe("illisible"))
    }
}
