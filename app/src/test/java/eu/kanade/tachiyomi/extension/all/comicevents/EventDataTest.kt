package eu.kanade.tachiyomi.extension.all.comicevents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EventDataTest {

    private val events = EventParser.parse(File("src/main/assets/events.json").readText())

    @Test
    fun bundledEventsParse() {
        assertTrue(events.size > 600)
        assertEquals(events.size, events.distinctBy { it.id }.size)
    }

    @Test
    fun filterOptionsMatchTheData() {
        assertEquals(events.mapNotNull { it.reception }.toSet(), RECEPTIONS.toSet())
        assertEquals(events.map { it.tone }.toSet(), TONES.toSet())
    }

    @Test
    fun yearsCoverTheWholeEvent() {
        val gauntlet = events.first { it.name == "The Infinity Gauntlet" }
        assertEquals(1991..1992, gauntlet.years)
        val cerebus = events.first { it.name == "Cerebus" }
        assertEquals(1977..2004, cerebus.years)
    }
}
