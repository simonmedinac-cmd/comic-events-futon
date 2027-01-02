package eu.kanade.tachiyomi.extension.all.comicevents

import org.json.JSONObject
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
    fun coversOnlyPromiseEventsThatCanBeRead() {
        val covers = JSONObject(File("src/main/assets/covers.json").readText())
        // A cover tells the reader there is a comic behind it, so an event with nothing to open carries none.
        val empty = events.filter { event -> event.readingOrder.none { it.sitePath != null } }
        assertEquals(emptyList<String>(), empty.filter { covers.has("${it.id}") }.map { it.name })
        val ids = events.map { "${it.id}" }.toSet()
        assertEquals(emptyList<String>(), covers.keys().asSequence().filterNot { it in ids }.toList())
    }

    @Test
    fun filterOptionsMatchTheData() {
        // Every option finds something, and its name is unique: Futon drops repeated names.
        val options = categories(events).flatMap { it.options }
        assertEquals(emptyList<String>(), options.filter { events.none(it.matches) }.map { it.name })
        assertEquals(options.size, options.distinctBy { it.name }.size)
    }

    private fun search(vararg names: String): List<ComicEvent> {
        val selected = categories(events).map { category -> category.options.filter { it.name in names } }
        assertEquals(names.size, selected.sumOf { it.size })
        return select(events, selected)
    }

    @Test
    fun filtersCombine() {
        val marvel = search("Editorial: Marvel").size
        val dc = search("Editorial: DC").size
        assertEquals(marvel + dc, search("Editorial: Marvel", "Editorial: DC").size)
        val complete = search("Editorial: Marvel", "Disponible: completo")
        assertEquals(true, complete.isNotEmpty() && complete.size < marvel)
        assertEquals(true, complete.all { it.publisher == "Marvel" && it.availability == Availability.COMPLETE })
        assertEquals(events.size, search().size)
    }

    @Test
    fun availabilityLevels() {
        fun level(name: String) = events.first { it.name == name }.availability
        assertEquals(Availability.COMPLETE, level("Avengers: Armageddon"))
        assertEquals(Availability.PARTIAL, level("Empyre"))
        assertEquals(Availability.SCARCE, level("The Darkness"))
        assertEquals(Availability.COLLECTED, level("The Dark Phoenix Saga"))
        assertEquals(Availability.NONE, level("Cerebus"))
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
        // Not on readcomicsonline.ru, but xoxocomic.com carries the 2011 run: never another run's #37.
        assertEquals("xoxo:batman-2011/issue-37", path("Batman: Endgame", "Batman", "37"))
        // The site titles the classic run "The Amazing Spider Man 1963": the bare year is not a name.
        assertEquals("xoxo:the-amazing-spider-man-1963/issue-293", path("Kraven's Last Hunt", "Amazing Spider-Man", "293"))
        // Uploaded again under another number, and filed under another title.
        assertEquals("batman-2016/138.1", path("Gotham War", "Batman", "138"))
        assertEquals("batmanshadow-2017/1", path("Batman/The Shadow", "Batman/The Shadow", "1"))
        assertEquals("the-walking-dead-deluxe-2020/1", path("The Walking Dead", "The Walking Dead", "1"))
    }

    @Test
    fun collectionsComeLastAndCanBeRead() {
        val knightfall = events.first { it.name == "Batman: Knightfall" }.readingOrder
        assertEquals("[Recopilación] KnightFall Omnibus #1", knightfall.first { it.type == COLLECTION }.displayName)
        assertEquals("[Recopilación] KnightFall Omnibus #86", knightfall.last().displayName)
        for (event in events) {
            val collections = event.readingOrder.dropWhile { it.type != COLLECTION }
            assertEquals(event.name, true, collections.all { it.type == COLLECTION && it.sitePath != null })
        }
    }
}
