package eu.kanade.tachiyomi.extension.all.comicevents

import org.json.JSONArray
import org.json.JSONObject

private val YEAR = Regex("(19|20)\\d{2}")
private val NOT_SLUG = Regex("[^a-z0-9]+")

data class ComicEvent(
    val id: Int,
    val name: String,
    val publisher: String,
    val dates: String,
    val year: Int,
    val description: String,
    val genres: List<String>,
    val tone: String,
    val characters: List<String>,
    val score: Double?,
    val reception: String?,
    val receptionNote: String?,
    val popularity: Int?,
    val issueCount: Int,
    val readingOrder: List<ReadingEntry>,
    val sources: List<Pair<String, String>>,
    val wiki: String?,
) {
    /** From the first to the last year named in [dates], allowing for issues cover-dated a year later. */
    val years: IntRange
        get() {
            val lastYear = YEAR.findAll(dates).maxOfOrNull { it.value.toInt() } ?: year
            return year..maxOf(year + 1, lastYear)
        }

    val decade: Int get() = year / 10 * 10

    /** The reading order without the collected editions added after it. */
    val issues: List<ReadingEntry> get() = readingOrder.filter { it.type != COLLECTION }

    val isCollected: Boolean get() = readingOrder.any { it.type == COLLECTION }

    val availability: Availability by lazy {
        val share = issues.count { it.sitePath != null }.toDouble() / issues.size.coerceAtLeast(1)
        when {
            share >= 0.9 -> Availability.COMPLETE
            share >= 0.5 -> Availability.PARTIAL
            share > 0 -> Availability.SCARCE
            isCollected -> Availability.COLLECTED
            else -> Availability.NONE
        }
    }
}

/** How much of an event can be read on the site. */
enum class Availability(val label: String) {
    COMPLETE("completo"),
    PARTIAL("parcial"),
    SCARCE("escaso"),
    COLLECTED("recopilación"),
    NONE("nada"),
}

/** Entry type of an edition that collects the event; they come after its reading order. */
const val COLLECTION = 4

data class ReadingEntry(
    val type: Int,
    val series: String,
    val volume: String,
    val number: String,
    val hasWikiPage: Boolean,
    val wikiTitle: String?,
    /** "series-slug/chapter" on the reader site, or null when the issue was not there at the last import. */
    val sitePath: String?,
) {
    val typeName: String
        get() = when (type) {
            0 -> "Preludio"
            1 -> "Principal"
            2 -> "Tie-in"
            3 -> "Epílogo"
            COLLECTION -> "Recopilación"
            else -> ""
        }

    val displayName: String
        get() {
            val vol = if (volume.isNotEmpty()) " Vol. $volume" else ""
            val num = if (number.isNotEmpty()) " #$number" else ""
            val prefix = if (type != 1) "[$typeName] " else ""
            val missing = if (sitePath == null) " (no disponible)" else ""
            return "$prefix$series$vol$num$missing"
        }
}

object EventParser {

    fun parse(jsonString: String): List<ComicEvent> {
        val array = JSONArray(jsonString)
        val events = mutableListOf<ComicEvent>()
        for (i in 0 until array.length()) {
            events.add(parseEvent(array.getJSONObject(i)))
        }
        return events
    }

    private fun parseEvent(obj: JSONObject): ComicEvent {
        val genres = mutableListOf<String>()
        obj.optJSONArray("g")?.let { arr ->
            for (i in 0 until arr.length()) genres.add(arr.getString(i))
        }

        val characters = mutableListOf<String>()
        obj.optJSONArray("c")?.let { arr ->
            for (i in 0 until arr.length()) characters.add(arr.getString(i))
        }

        val readingOrder = mutableListOf<ReadingEntry>()
        obj.optJSONArray("o")?.let { arr ->
            for (i in 0 until arr.length()) {
                readingOrder.add(parseEntry(arr.getJSONArray(i)))
            }
        }

        val sources = mutableListOf<Pair<String, String>>()
        obj.optJSONArray("src")?.let { arr ->
            for (i in 0 until arr.length()) {
                val s = arr.getJSONArray(i)
                sources.add(s.getString(0) to s.getString(1))
            }
        }

        return ComicEvent(
            id = obj.getInt("id"),
            name = obj.getString("n"),
            publisher = obj.getString("p"),
            dates = obj.optString("w", ""),
            year = obj.getInt("y"),
            description = obj.optString("b", ""),
            genres = genres,
            tone = obj.optString("t", ""),
            characters = characters,
            score = if (obj.isNull("s")) null else obj.optDouble("s"),
            reception = if (obj.isNull("r")) null else obj.optString("r"),
            receptionNote = if (obj.isNull("rn")) null else obj.optString("rn"),
            popularity = if (obj.isNull("pv")) null else obj.optInt("pv"),
            issueCount = obj.optInt("k", 0),
            readingOrder = readingOrder,
            sources = sources,
            wiki = obj.optString("wk", "").ifEmpty { null }
        )
    }

    private fun parseEntry(arr: JSONArray): ReadingEntry {
        return ReadingEntry(
            type = arr.getInt(0),
            series = arr.getString(1),
            volume = arr.getString(2),
            number = arr.getString(3),
            hasWikiPage = if (arr.length() > 4) arr.getInt(4) == 1 else false,
            wikiTitle = if (arr.length() > 5) arr.optString(5).ifEmpty { null } else null,
            sitePath = if (arr.length() > 6) arr.optString(6).ifEmpty { null } else null,
        )
    }
}

/** Identifies a series inside chapter URLs. It is not the slug the reader site uses. */
fun seriesSlug(series: String, volume: String): String {
    var slug = series.lowercase()
        .replace("&", "and")
        .replace("'", "")
        .replace(NOT_SLUG, "-")
        .trim('-')
    if (volume.isNotEmpty() && volume != "1") {
        slug = "$slug-vol-$volume"
    }
    return slug
}
