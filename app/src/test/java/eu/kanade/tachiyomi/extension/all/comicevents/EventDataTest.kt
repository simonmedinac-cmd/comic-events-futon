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

    @Test
    fun issuesLinkToTheRightRun() {
        fun path(event: String, series: String, number: String) = events.first { it.name == event }
            .readingOrder.first { it.series == series && it.number == number }.sitePath
        assertEquals("the-amazing-spiderman-2022/43", path("Gang War", "Amazing Spider-Man", "43"))
        // The 2014 issue is not on the site; the one from the 2016 run is another comic.
        assertEquals(null, path("Batman: Endgame", "Batman", "37"))
    }
}
