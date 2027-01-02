package eu.kanade.tachiyomi.extension.all.comicevents

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderSiteTest {

    private val base = "https://readcomicsonline.ru/"

    @Test
    fun titleYears() {
        fun years(title: String) = SiteComic(title, "x").let { Triple(it.name, it.startYear, it.endYear) }
        assertEquals(Triple("batman", 2016, null), years("Batman (2016-)"))
        assertEquals(Triple("infinity gauntlet", 1991, 1992), years("Infinity Gauntlet (1991-1992)"))
        assertEquals(Triple("infinity wars", 2018, 2018), years("Infinity Wars (2018)"))
        assertEquals(Triple("action comics", 2011, 2016), years("Action Comics (2011-2016) (New 52)"))
        assertEquals(Triple("2000 ad", null, null), years("2000 AD"))
        assertEquals("amazing spider man", SiteComic("The Amazing Spider-Man (2022-)", "x").name)
    }

    @Test
    fun picksTheRunPublishedThatYear() {
        val comics = listOf(
            SiteComic("Batman (2011-2016)", "batman-20112016"),
            SiteComic("Batman (2016-)", "batman-2016"),
            SiteComic("Batman (2025-)", "batman-2025"),
            SiteComic("Absolute Batman (2024-)", "absolute-batman-2024"),
        )
        assertEquals("batman-20112016", pickComic(comics, "Batman", 2014..2015)?.slug)
        assertEquals("batman-2016", pickComic(comics, "Batman", 2016..2017)?.slug)
        assertEquals("batman-2016", pickComic(comics, "Batman", 2022..2023)?.slug)
        assertEquals("batman-2025", pickComic(comics, "Batman", 2026..2027)?.slug)
    }

    @Test
    fun neverFallsBackToAnotherComic() {
        val comics = listOf(
            SiteComic("Batman (2016-)", "batman-2016"),
            SiteComic("Avengers (1963-1996)", "avengers-19631996"),
        )
        assertNull(pickComic(comics, "Batman", 1988..1989))
        assertNull(pickComic(comics, "Avengers", 2015..2016))
        assertNull(pickComic(comics, "Silver Surfer", 1990..1991))
    }

    @Test
    fun acceptsSeriesThatStartDuringTheEventOrHaveNoYear() {
        val comics = listOf(SiteComic("Azrael (1995-2003)", "azrael-19952003"), SiteComic("2000 AD", "2000-ad"))
        assertEquals("azrael-19952003", pickComic(comics, "Azrael", 1993..1995)?.slug)
        assertEquals("2000-ad", pickComic(comics, "2000 AD", 1978..1979)?.slug)
    }

    @Test
    fun searchResultsIgnoreLinksWithoutCover() {
        val document = Jsoup.parse(
            """
            <nav><a href="/comic/popular-2020">Popular</a></nav>
            <div><a href="$base/comic/xmen-2024"><img src="c.jpg"><p>X-Men (2024-)</p></a></div>
            <div><a href="/comic/xmen-2024/5"><img src="c.jpg"><p>X-Men (2024-)</p></a></div>
            """,
            base,
        )
        assertEquals(listOf(SiteComic("X-Men (2024-)", "xmen-2024")), parseSearchResults(document))
    }

    @Test
    fun pageImagesPreferLazyAttributes() {
        val document = Jsoup.parse(
            """
            <div id="reader-all">
              <img src="/loading.gif" data-src=" https://cdn.example/1.jpg ">
              <img src="/uploads/2.jpg">
              <img alt="empty">
            </div>
            """,
            base,
        )
        assertEquals(
            listOf("https://cdn.example/1.jpg", "https://readcomicsonline.ru/uploads/2.jpg"),
            parsePageImages(document),
        )
    }

    @Test
    fun pageImagesAreFoundInScripts() {
        val document = Jsoup.parse(
            """
            <img src="/uploads/manga/xmen-2024/cover/cover_250x350.jpg">
            <script>var pages = [{"u":"https:\/\/cdn.example\/xmen-2024\/chapters\/5\/01.jpg"},
            {"u":"\/uploads\/manga\/xmen-2024\/chapters\/5\/02.webp"}];</script>
            """,
            base,
        )
        assertEquals(
            listOf(
                "https://cdn.example/xmen-2024/chapters/5/01.jpg",
                "https://readcomicsonline.ru/uploads/manga/xmen-2024/chapters/5/02.webp",
            ),
            parsePageImages(document),
        )
    }
}
