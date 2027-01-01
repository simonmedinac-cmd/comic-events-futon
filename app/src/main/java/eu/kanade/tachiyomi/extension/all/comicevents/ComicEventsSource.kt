package eu.kanade.tachiyomi.extension.all.comicevents

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import rx.Observable
import java.net.URLEncoder

class ComicEventsSource : HttpSource() {

    override val name = "Comic Events"
    override val baseUrl = "https://readcomicsonline.ru"
    override val lang = "en"
    override val supportsLatest = true

    // Pinned so the source id never changes when name/lang are edited.
    // Must stay in sync with the "id" field in index.min.json.
    override val id: Long = 7654321098765432L

    override val client: OkHttpClient = network.client

    override fun headersBuilder(): Headers.Builder = Headers.Builder()
        .add("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
        .add("Referer", "$baseUrl/")
        .add("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
        .add("Accept-Language", "en-US,en;q=0.5")

    private val pageSize = 20

    private val events: List<ComicEvent> by lazy {
        val stream = javaClass.getResourceAsStream("/assets/events.json")
            ?: javaClass.classLoader!!.getResourceAsStream("assets/events.json")!!
        val json = stream.bufferedReader().use { it.readText() }
        EventParser.parse(json)
    }

    private val slugCache = mutableMapOf<String, String?>()

    // Popular (by popularity)

    override fun fetchPopularManga(page: Int): Observable<MangasPage> {
        val sorted = events.filter { it.readingOrder.isNotEmpty() }
            .sortedByDescending { it.popularity ?: 0 }
        return Observable.just(paginateEvents(sorted, page))
    }

    override fun popularMangaRequest(page: Int): Request = throw UnsupportedOperationException()
    override fun popularMangaParse(response: Response): MangasPage = throw UnsupportedOperationException()

    // Latest (by year desc)

    override fun fetchLatestUpdates(page: Int): Observable<MangasPage> {
        val sorted = events.filter { it.readingOrder.isNotEmpty() }
            .sortedByDescending { it.year }
        return Observable.just(paginateEvents(sorted, page))
    }

    override fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException()
    override fun latestUpdatesParse(response: Response): MangasPage = throw UnsupportedOperationException()

    // Search

    override fun fetchSearchManga(page: Int, query: String, filters: FilterList): Observable<MangasPage> {
        var filtered = events.filter { it.readingOrder.isNotEmpty() }

        if (query.isNotBlank()) {
            val q = query.lowercase()
            filtered = filtered.filter { event ->
                event.name.lowercase().contains(q) ||
                    event.characters.any { c -> c.lowercase().contains(q) } ||
                    event.description.lowercase().contains(q)
            }
        }

        filtered = applyFilters(filtered, filters)
        return Observable.just(paginateEvents(filtered, page))
    }

    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request =
        throw UnsupportedOperationException()
    override fun searchMangaParse(response: Response): MangasPage = throw UnsupportedOperationException()

    override fun getFilterList(): FilterList = buildFilterList(events)

    // Manga details

    override fun fetchMangaDetails(manga: SManga): Observable<SManga> {
        val eventId = manga.url.removePrefix("/event/").toIntOrNull()
            ?: return Observable.just(manga)
        val event = events.find { it.id == eventId }
            ?: return Observable.just(manga)
        return Observable.just(eventToManga(event).apply { initialized = true })
    }

    override fun mangaDetailsRequest(manga: SManga): Request = throw UnsupportedOperationException()
    override fun mangaDetailsParse(response: Response): SManga = throw UnsupportedOperationException()

    // Chapter list (reading order)

    override fun fetchChapterList(manga: SManga): Observable<List<SChapter>> {
        val eventId = manga.url.removePrefix("/event/").toIntOrNull()
            ?: return Observable.just(emptyList())
        val event = events.find { it.id == eventId }
            ?: return Observable.just(emptyList())

        val chapters = event.readingOrder.mapIndexed { index, entry ->
            SChapter.create().apply {
                val slug = seriesSlug(entry.series, entry.volume)
                url = "/read/$slug/${entry.number}/${event.id}/$index"
                name = "${index + 1}. ${entry.displayName}"
                chapter_number = (index + 1).toFloat()
            }
        }

        return Observable.just(chapters)
    }

    override fun chapterListRequest(manga: SManga): Request = throw UnsupportedOperationException()
    override fun chapterListParse(response: Response): List<SChapter> = throw UnsupportedOperationException()

    // Page list (from readcomicsonline.ru)

    override fun fetchPageList(chapter: SChapter): Observable<List<Page>> {
        return Observable.fromCallable { getPageList(chapter) }
    }

    private fun getPageList(chapter: SChapter): List<Page> {
        val parts = chapter.url.removePrefix("/read/").split("/")
        val guessedSlug = parts[0]
        val issueNumber = parts[1]
        val eventId = parts[2].toInt()
        val chapterIndex = parts[3].toInt()

        val event = events.find { it.id == eventId }!!
        val entry = event.readingOrder[chapterIndex]

        val cacheKey = "${entry.series}||${entry.volume}"
        val cachedSlug = slugCache[cacheKey]

        if (cachedSlug != null) {
            return fetchPagesFromSlug(cachedSlug, issueNumber)
        }

        // Try direct slug first
        val directUrl = "$baseUrl/comic/$guessedSlug/$issueNumber"
        try {
            val response = client.newCall(
                Request.Builder().url(directUrl).headers(headers).build()
            ).execute()
            val body = response.body?.string() ?: ""
            val doc = Jsoup.parse(body, directUrl)
            val pages = doc.select("#reader-all img, .chapter-container img, img.chapter-img")
            if (pages.isNotEmpty()) {
                slugCache[cacheKey] = guessedSlug
                return pages.mapIndexed { i: Int, img: org.jsoup.nodes.Element ->
                    val src = img.attr("src").ifEmpty { img.attr("data-src") }
                    Page(i, imageUrl = src)
                }
            }
        } catch (_: Exception) {
            // Fall through to search
        }

        return searchAndFetchPages(entry, issueNumber, cacheKey)
    }

    private fun fetchPagesFromSlug(slug: String, issueNumber: String): List<Page> {
        val url = "$baseUrl/comic/$slug/$issueNumber"
        val response = client.newCall(
            Request.Builder().url(url).headers(headers).build()
        ).execute()
        val body = response.body?.string() ?: ""
        val doc = Jsoup.parse(body, url)
        return doc.select("#reader-all img, .chapter-container img, img.chapter-img")
            .mapIndexed { i: Int, img: org.jsoup.nodes.Element ->
                val src = img.attr("src").ifEmpty { img.attr("data-src") }
                Page(i, imageUrl = src)
            }
    }

    private fun searchAndFetchPages(
        entry: ReadingEntry,
        issueNumber: String,
        cacheKey: String
    ): List<Page> {
        val searchQuery = URLEncoder.encode(entry.series, "UTF-8")
        val searchUrl = "$baseUrl/advanced-search?name=$searchQuery"

        val searchResponse = client.newCall(
            Request.Builder().url(searchUrl).headers(headers).build()
        ).execute()
        val searchBody = searchResponse.body?.string() ?: ""
        val searchDoc = Jsoup.parse(searchBody, searchUrl)
        val links = searchDoc.select("a[href*=/comic/]")

        val seriesLower = entry.series.lowercase()
        val matchedLink = links.firstOrNull { link ->
            val text = link.text().lowercase()
            text == seriesLower || text.startsWith(seriesLower)
        } ?: links.firstOrNull()

        if (matchedLink != null) {
            val comicPath = matchedLink.attr("href")
                .replace(baseUrl, "")
                .trimEnd('/')
            val slug = comicPath.removePrefix("/comic/")
            slugCache[cacheKey] = slug

            return fetchPagesFromSlug(slug, issueNumber)
        }

        return listOf(Page(0, imageUrl = ""))
    }

    override fun pageListRequest(chapter: SChapter): Request = throw UnsupportedOperationException()
    override fun pageListParse(response: Response): List<Page> = throw UnsupportedOperationException()

    // Image URL

    override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()

    // Helpers

    private fun paginateEvents(events: List<ComicEvent>, page: Int): MangasPage {
        val start = (page - 1) * pageSize
        if (start >= events.size) return MangasPage(emptyList(), false)
        val end = minOf(start + pageSize, events.size)
        val mangas = events.subList(start, end).map { eventToManga(it) }
        return MangasPage(mangas, end < events.size)
    }

    private fun eventToManga(event: ComicEvent): SManga = SManga.create().apply {
        url = "/event/${event.id}"
        title = event.name
        artist = event.publisher
        author = event.publisher

        val parts = mutableListOf<String>()
        parts.add(event.description)
        parts.add("")
        parts.add("Fechas: ${event.dates}")
        parts.add("Editorial: ${event.publisher}")
        if (event.tone.isNotEmpty()) parts.add("Tono: ${event.tone}")
        if (event.characters.isNotEmpty()) parts.add("Personajes: ${event.characters.joinToString(", ")}")
        if (event.reception != null) parts.add("Recepcion: ${event.reception}")
        if (event.receptionNote != null) parts.add("  ${event.receptionNote}")
        if (event.score != null) parts.add("Score: ${event.score}")
        parts.add("Numeros: ${event.issueCount}")
        if (event.genres.isNotEmpty()) parts.add("Generos: ${event.genres.joinToString(", ")}")
        description = parts.joinToString("\n")

        genre = (listOf(event.publisher, event.tone) + event.genres).joinToString(", ")
        status = SManga.COMPLETED

        val firstSeries = event.readingOrder.firstOrNull()
        if (firstSeries != null) {
            val slug = seriesSlug(firstSeries.series, firstSeries.volume)
            thumbnail_url = "$baseUrl/uploads/manga/$slug/cover/cover_250x350.jpg"
        }
    }
}
