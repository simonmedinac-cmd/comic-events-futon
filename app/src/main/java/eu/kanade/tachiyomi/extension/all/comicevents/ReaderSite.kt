package eu.kanade.tachiyomi.extension.all.comicevents

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

private const val SEARCH_RESULT_SELECTOR = "div a[href*=/comic/]:has(img)"
private const val NEXT_PAGE_SELECTOR = "a[rel=next]"
private const val PAGE_IMAGE_SELECTOR = "#reader-all img"

/** Preludes may come from a run that ended shortly before the event. */
private const val MAX_YEARS_SINCE_END = 3

private val YEARS_SUFFIX = Regex("""\((\d{4})\s*(-?)\s*(\d{4})?\s*-?\s*\)\s*$""")
private val APOSTROPHES = Regex("['’]")
private val NOT_ALPHANUMERIC = Regex("[^a-z0-9]+")
private val LAZY_IMAGE_ATTRIBUTES = listOf("data-background-image", "data-cfsrc", "data-lazy-src", "data-src", "src")

/** A comic as listed by the site, e.g. "Batman (2016-)", "Infinity Gauntlet (1991-1992)" or "2000 AD". */
data class SiteComic(val title: String, val slug: String) {
    private val years = YEARS_SUFFIX.find(title)

    val name: String = normalizeTitle(title.replace(YEARS_SUFFIX, ""))
    val startYear: Int? = years?.groupValues?.get(1)?.toInt()

    /** Null while the series is open-ended, as in "(2016-)". */
    val endYear: Int? = years?.groupValues?.let { (_, start, dash, end) ->
        if (end.isNotEmpty()) end.toInt() else if (dash.isEmpty()) start.toInt() else null
    }
}

fun normalizeTitle(title: String): String = title.lowercase()
    .replace("&", " and ")
    .replace(APOSTROPHES, "")
    .replace(NOT_ALPHANUMERIC, " ")
    .trim()
    .removePrefix("the ")

fun parseSearchResults(document: Document): List<SiteComic> = document.select(SEARCH_RESULT_SELECTOR)
    .mapNotNull { link ->
        val slug = link.absUrl("href").substringAfter("/comic/", "").substringBefore('/').substringBefore('?')
        val title = link.selectFirst("p")?.text() ?: link.text()
        if (slug.isEmpty() || title.isBlank()) null else SiteComic(title, slug)
    }
    .distinctBy { it.slug }

fun hasNextPage(document: Document): Boolean = document.selectFirst(NEXT_PAGE_SELECTOR) != null

fun parsePageImages(document: Document): List<String> = document.select(PAGE_IMAGE_SELECTOR)
    .map(::imageUrl)
    .filter { it.isNotEmpty() }

private fun imageUrl(image: Element): String {
    val attribute = LAZY_IMAGE_ATTRIBUTES.firstOrNull { image.attr(it).isNotBlank() } ?: return ""
    image.attr(attribute, image.attr(attribute).trim())
    return image.absUrl(attribute)
}

/**
 * Picks the run of [series] that was being published in [years]. The site tells relaunches apart by start
 * year, not by volume number. Returns null rather than another series or a run from another time.
 */
fun pickComic(comics: List<SiteComic>, series: String, years: IntRange): SiteComic? {
    val wanted = normalizeTitle(series)
    val matches = comics.filter { it.name == wanted }
    val dated = matches.filter { comic ->
        val start = comic.startYear ?: return@filter false
        start <= years.last && (comic.endYear ?: start.coerceAtLeast(years.first)) >= years.first - MAX_YEARS_SINCE_END
    }
    val (before, during) = dated.partition { it.startYear!! <= years.first }
    return before.maxByOrNull { it.startYear!! }
        ?: during.minByOrNull { it.startYear!! }
        ?: matches.firstOrNull { it.startYear == null }
}
