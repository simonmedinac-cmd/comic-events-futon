package eu.kanade.tachiyomi.extension.all.comicevents

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import rx.Observable
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

private const val PAGE_SIZE = 20
private const val MAX_SEARCH_PAGES = 8

/** Issues imported from xoxocomic.com carry this prefix in their sitePath. */
private const val XOXO_PREFIX = "xoxo:"
private const val XOXO_BASE_URL = "https://xoxocomic.com"
private const val XOXO_HOST = "xoxocomic.com"

/** Paths of the page images, to tell them from the reader pages that hold them. */
private val IMAGE_PATH = Regex("""\.(?:jpe?g|png|webp|gif|avif)$""", RegexOption.IGNORE_CASE)

/** What a browser accepts when it is an <img> asking, not a document. */
private const val IMAGE_ACCEPT = "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"

/** Headers worth naming in an error: what the request carried, and what the refusal came back with. */
private val SHOWN_REQUEST_HEADERS = listOf("Referer", "User-Agent", "Accept")
private val SHOWN_RESPONSE_HEADERS =
    listOf("Server", "Content-Type", "Content-Length", "CF-Ray", "cf-mitigated", "Location")

/** Between facts that share a line of the description. */
private const val SEPARATOR = " \u00b7 "

/** Starts each group of facts, so they stay apart even when the description is run into one line. */
private const val BULLET = "\u2022"

class ComicEventsSource : HttpSource() {

    override val name = "Comic Events"
    override val baseUrl = "https://readcomicsonline.ru"
    override val lang = "en"
    override val supportsLatest = true

    // Pinned: Futon finds the source by this id, so it must not change when name or lang do.
    override val id: Long = 7654321098765432L

    // No User-Agent on purpose: Futon then fills in the one its WebView uses. Cloudflare only accepts the captcha
    // clearance from the User-Agent that solved it, and HttpSource's default is a fixed one that never matches.
    override fun headersBuilder(): Headers.Builder =
        super.headersBuilder().removeAll("User-Agent").add("Referer", "$baseUrl/")

    // Futon fetches covers and page images itself, with the headers above, which name readcomicsonline.ru.
    // xoxocomic.com turns away a request that names another site, so each one leaves with its own host's Referer.
    override val client: OkHttpClient = network.client.newBuilder()
        .addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(
                when {
                    // Every xoxocomic.com page carries <meta name="referrer" content="no-referrer">, so the
                    // browser asks for the image with no Referer at all, and the site turns away a request
                    // that brings one. Ask the way that page's own <img> does.
                    isXoxoImage(request.url) -> request.newBuilder()
                        .removeHeader("Referer")
                        .header("Accept", IMAGE_ACCEPT)
                        .header("Sec-Fetch-Dest", "image")
                        .header("Sec-Fetch-Mode", "no-cors")
                        .header("Sec-Fetch-Site", "same-origin")
                        .build()
                    // Everything else names the site's own root, which is what readcomicsonline.ru wants.
                    else -> {
                        val referer = "https://${request.url.host}/"
                        if (request.header("Referer") == referer) {
                            request
                        } else {
                            request.newBuilder().header("Referer", referer).build()
                        }
                    }
                },
            )
        }
        // xoxocomic.com answers an image request with an error status even when the body IS the image, so
        // going by the status alone fails every page. Keiyoushi's own XoxoComics extension rewrites the same
        // way. The content type is the guard: a real block page is HTML and still fails, as it should.
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val response = chain.proceed(request)
            when {
                // Only an outright failure: a redirect is the chain's business, not ours.
                response.code < 400 -> response
                request.url.host.endsWith(XOXO_HOST) && response.code < 500 &&
                    response.header("Content-Type").orEmpty().startsWith("image/") ->
                    response.newBuilder().code(200).message("OK").build()
                // The reader would otherwise report a bare status, which never said whether the refusal came
                // from Cloudflare, from hotlink protection, or from the issue simply being gone.
                IMAGE_PATH.containsMatchIn(request.url.encodedPath) -> {
                    val detail = describe(response)
                    response.close()
                    throw IOException(detail)
                }
                else -> response
            }
        }
        .build()

    private fun isXoxoImage(url: HttpUrl): Boolean =
        url.host.endsWith(XOXO_HOST) && IMAGE_PATH.containsMatchIn(url.encodedPath)

    private val events: List<ComicEvent> by lazy {
        EventParser.parse(readAsset("events.json")).filter { it.readingOrder.isNotEmpty() }
    }
    private val eventsById by lazy { events.associateBy { it.id } }
    private val eventsByPopularity by lazy { events.sortedByDescending { it.popularity ?: 0 } }
    private val eventsByYear by lazy { events.sortedByDescending { it.year } }
    private val covers by lazy { JSONObject(readAsset("covers.json")) }
    private val firstPageCovers = ConcurrentHashMap<Int, String>()

    /** First year each numbered volume shows up, which is close to the year it started. */
    private val volumeYears: Map<Pair<String, String>, Int> by lazy {
        val years = HashMap<Pair<String, String>, Int>()
        for (event in events) {
            for (entry in event.readingOrder) {
                if (entry.volume.isEmpty()) continue
                val key = entry.series to entry.volume
                years[key] = minOf(years[key] ?: event.year, event.year)
            }
        }
        years
    }

    private val slugCache = ConcurrentHashMap<SeriesRun, String>()

    private data class SeriesRun(val series: String, val years: IntRange)

    private class IssueTarget(val run: SeriesRun, val number: String, val sitePath: String?)

    // Popular (by popularity)

    override fun fetchPopularManga(page: Int): Observable<MangasPage> {
        return Observable.just(paginateEvents(eventsByPopularity, page))
    }

    override fun popularMangaRequest(page: Int): Request = throw UnsupportedOperationException()
    override fun popularMangaParse(response: Response): MangasPage = throw UnsupportedOperationException()

    // Latest (by year desc)

    override fun fetchLatestUpdates(page: Int): Observable<MangasPage> {
        return Observable.just(paginateEvents(eventsByYear, page))
    }

    override fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException()
    override fun latestUpdatesParse(response: Response): MangasPage = throw UnsupportedOperationException()

    // Search

    override fun fetchSearchManga(page: Int, query: String, filters: FilterList): Observable<MangasPage> {
        var filtered = events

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

    override fun fetchMangaDetails(manga: SManga): Observable<SManga> = Observable.fromCallable {
        val event = findEvent(manga)
        eventToManga(event).apply {
            if (thumbnail_url == null) thumbnail_url = firstPageCover(event)
            initialized = true
        }
    }

    /**
     * Events no wiki had a cover for. An issue's first page is its cover, so the first issue the reader can open
     * stands in for the event. Only here, never in eventToManga: the browse grid would fetch twenty at once.
     */
    private fun firstPageCover(event: ComicEvent): String? {
        firstPageCovers[event.id]?.let { return it }
        val path = event.readingOrder.firstNotNullOfOrNull { it.sitePath } ?: return null
        val pageUrl = issuePathUrl(path)
        val image = runCatching {
            parsePageImages(client.newCall(siteRequest(pageUrl)).execute().toDocument()).firstOrNull()
        }.getOrNull() ?: return null // Cloudflare, or the issue moved: the placeholder is better than a crash.
        firstPageCovers[event.id] = image
        return image
    }

    // Only used for "open in browser": the event has no page on the reader site.
    override fun mangaDetailsRequest(manga: SManga): Request =
        siteRequest((findEvent(manga).sources.firstOrNull()?.second ?: baseUrl).toHttpUrl())

    override fun mangaDetailsParse(response: Response): SManga = throw UnsupportedOperationException()

    private fun findEvent(manga: SManga): ComicEvent {
        val id = manga.url.removePrefix("/event/").toIntOrNull()
        return eventsById[id] ?: throw IOException("This event is no longer in Comic Events")
    }

    // Chapter list (reading order)

    override fun fetchChapterList(manga: SManga): Observable<List<SChapter>> = Observable.fromCallable {
        val event = findEvent(manga)
        event.readingOrder.mapIndexed { index, entry ->
            SChapter.create().apply {
                url = "/read/${issueKey(entry)}/${event.id}/$index"
                name = "${index + 1}. ${entry.displayName}"
                chapter_number = (index + 1).toFloat()
            }
        }
    }

    override fun chapterListRequest(manga: SManga): Request = throw UnsupportedOperationException()
    override fun chapterListParse(response: Response): List<SChapter> = throw UnsupportedOperationException()

    private fun issueKey(entry: ReadingEntry) = "${seriesSlug(entry.series, entry.volume)}/${entry.number}"

    private fun issueTarget(chapter: SChapter): IssueTarget {
        val (slug, number, eventId, index) = chapter.url.removePrefix("/read/").split("/")
        val event = eventsById[eventId.toInt()]
        val order = event?.readingOrder.orEmpty()
        // The position shifts when the reading order is updated, so the issue itself is checked too.
        val entry = order.getOrNull(index.toInt())?.takeIf { issueKey(it) == "$slug/$number" }
            ?: order.firstOrNull { issueKey(it) == "$slug/$number" }
        if (event == null || entry == null) {
            throw IOException("This issue is no longer in the reading order. Refresh the event.")
        }
        val volumeYear = volumeYears[entry.series to entry.volume]
        val years = if (volumeYear != null) volumeYear..volumeYear + 1 else event.years
        return IssueTarget(SeriesRun(entry.series, years), entry.number.ifEmpty { "1" }, entry.sitePath)
    }

    // Page list (from the reader site)
    //
    // The first request goes through HttpSource and the next ones are derived from it, because Futon tags it
    // with this source. Untagged requests cannot open the Cloudflare captcha and fail as "blocked by the server".

    override fun pageListRequest(chapter: SChapter): Request {
        val target = issueTarget(chapter)
        val slug = slugCache[target.run]
        val url = when {
            target.sitePath != null -> issuePathUrl(target.sitePath)
            slug != null -> issueUrl(slug, target.number)
            // Not there at the last import, but it may have been added since.
            else -> searchUrl(searchQueries(target.run).first(), 1)
        }
        return siteRequest(url).newBuilder().tag(IssueTarget::class.java, target).build()
    }

    override fun pageListParse(response: Response): List<Page> {
        val request = response.request
        val target = checkNotNull(request.tag(IssueTarget::class.java)) { "Request without issue" }
        if (request.url.pathSegments.first() == "comic") return parseIssue(response)

        val comic = findComic(request, response.toDocument(), target.run)
        val issueRequest = request.newBuilder().url(issueUrl(comic.slug, target.number)).build()
        return parseIssue(client.newCall(issueRequest).execute()).also { slugCache[target.run] = comic.slug }
    }

    override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()

    /** On xoxocomic.com "/all" puts every page of the issue on one screen. */
    private fun issuePathUrl(sitePath: String): HttpUrl = when {
        sitePath.startsWith(XOXO_PREFIX) ->
            "$XOXO_BASE_URL/comic/${sitePath.removePrefix(XOXO_PREFIX)}/all".toHttpUrl()
        else -> "$baseUrl/comic/$sitePath".toHttpUrl()
    }

    private fun parseIssue(response: Response): List<Page> {
        val url = response.request.url
        if (response.code == 404) {
            response.close()
            throw IOException("This issue is not on ${url.host}: $url")
        }
        val document = response.toDocument()
        val images = parsePageImages(document)
        if (images.isEmpty()) throw IOException("No pages found at $url\n${describePage(document)}")
        return images.mapIndexed { index, image -> Page(index, imageUrl = image) }
    }

    private fun findComic(request: Request, firstResults: Document, run: SeriesRun): SiteComic {
        var results: Document? = firstResults
        for (query in searchQueries(run)) {
            val comics = mutableListOf<SiteComic>()
            for (page in 1..MAX_SEARCH_PAGES) {
                val document = results
                    ?: client.newCall(request.newBuilder().url(searchUrl(query, page)).build()).execute().toDocument()
                results = null
                comics += parseSearchResults(document)
                if (!hasNextPage(document)) break
            }
            pickComic(comics, run.series, run.years)?.let { return it }
        }
        throw IOException("${run.series} (${run.years.first}) is not on readcomicsonline.ru")
    }

    /** Titles end in "(year)", so "Batman (" skips most of the unrelated results that "Batman" returns. */
    private fun searchQueries(run: SeriesRun): List<String> {
        val series = run.series.removePrefix("The ")
        return listOf("$series (", series)
    }

    private fun searchUrl(query: String, page: Int): HttpUrl = baseUrl.toHttpUrl().newBuilder()
        .addPathSegment("advanced-search")
        .addQueryParameter("name", query)
        .addQueryParameter("page", page.toString())
        .build()

    private fun issueUrl(slug: String, number: String): HttpUrl = baseUrl.toHttpUrl().newBuilder()
        .addPathSegment("comic")
        .addPathSegment(slug)
        .addPathSegment(number)
        .build()

    // The Referer follows the target site: xoxocomic.com rejects requests that name another one.
    private fun siteRequest(url: HttpUrl): Request = Request.Builder().url(url)
        .headers(headers.newBuilder().set("Referer", "https://${url.host}/").build())
        .build()

    /**
     * What was asked and what came back, for the message the reader shows. Server and CF-Ray tell a Cloudflare
     * block from an ordinary refusal; the headers sent say which of them the request actually carried, and the
     * cookie names say whether the clearance from the captcha was sent along. No cookie value is included.
     */
    private fun describe(response: Response): String {
        val request = response.request
        val sent = SHOWN_REQUEST_HEADERS.joinToString(" ") { "$it=${request.header(it)?.take(80) ?: "-"}" }
        val got = SHOWN_RESPONSE_HEADERS.joinToString(" ") { "$it=${response.header(it)?.take(80) ?: "-"}" }
        val cookies = request.header("Cookie").orEmpty()
            .split(";").mapNotNull { it.substringBefore("=").trim().ifEmpty { null } }
        return "HTTP ${response.code} ${request.url}\n" +
            "sent: $sent cookies=[${cookies.joinToString()}]\n" +
            "got: $got"
    }

    private fun Response.toDocument(): Document = use {
        if (!isSuccessful) throw IOException(describe(this))
        Jsoup.parse(body?.string().orEmpty(), request.url.toString())
    }

    // Helpers

    private fun readAsset(name: String): String {
        val stream = checkNotNull(javaClass.getResourceAsStream("/assets/$name")) { "Missing asset $name" }
        return stream.bufferedReader().use { it.readText() }
    }

    private fun paginateEvents(events: List<ComicEvent>, page: Int): MangasPage {
        val start = (page - 1) * PAGE_SIZE
        if (start >= events.size) return MangasPage(emptyList(), false)
        val end = minOf(start + PAGE_SIZE, events.size)
        val mangas = events.subList(start, end).map { eventToManga(it) }
        return MangasPage(mangas, end < events.size)
    }

    private fun eventToManga(event: ComicEvent): SManga = SManga.create().apply {
        url = "/event/${event.id}"
        title = event.name
        artist = event.publisher
        author = event.publisher

        // Futon renders the description as Markdown, where a single newline is only a space. Blank lines are
        // what makes a paragraph, so related facts share a line and every group stands on its own.
        val blocks = mutableListOf(event.description)
        blocks.add(listOf(event.dates, event.publisher, "${event.issueCount} issues").joinToString(SEPARATOR))
        val available = event.issues.count { it.sitePath != null }
        blocks.add("Available: ${event.availability.label} ($available of ${event.issues.size})")

        val kind = mutableListOf<String>()
        if (event.tone.isNotEmpty()) kind.add("Tone: ${event.tone}")
        if (event.genres.isNotEmpty()) kind.add("Genres: ${event.genres.joinToString(", ")}")
        if (kind.isNotEmpty()) blocks.add(kind.joinToString(SEPARATOR))

        if (event.characters.isNotEmpty()) blocks.add("Characters: ${event.characters.joinToString(", ")}")

        val reception = mutableListOf<String>()
        if (event.reception != null) reception.add("Reception: ${event.reception}")
        if (event.score != null) reception.add("Score: ${event.score}")
        if (reception.isNotEmpty()) blocks.add(reception.joinToString(SEPARATOR))
        event.receptionNote?.let { blocks.add(it) }

        val collections = event.readingOrder.filter { it.type == COLLECTION }
        if (collections.isNotEmpty()) {
            val title = collections.first().series
            blocks.add("Collected edition at the end of the list: $title (${collections.size} in all)")
        }
        // Futon runs the description together into one line, so a blank line alone does not separate the
        // groups. Each carries a bullet too, which reads as a list whether or not the line breaks survive.
        description = blocks.first() + blocks.drop(1).joinToString("") { "\n\n$BULLET $it" }

        // No genres: Futon would offer them as filters, but under keys that never match the ones in the filter list.
        status = SManga.COMPLETED

        thumbnail_url = covers.optString(event.id.toString()).ifEmpty { null }
    }
}
