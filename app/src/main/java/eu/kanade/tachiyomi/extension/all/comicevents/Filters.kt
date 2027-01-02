package eu.kanade.tachiyomi.extension.all.comicevents

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList

/** Publishers with fewer events than this share one option. */
private const val MIN_PUBLISHER_EVENTS = 5
private const val MAX_CHARACTERS = 12

/**
 * One option of a category, e.g. "Editorial: Marvel". Futon shows the options of every category in a single
 * alphabetical list without headings, so each one names its category.
 */
class OptionFilter(category: String, option: String, val matches: (ComicEvent) -> Boolean) :
    Filter.CheckBox("$category: $option")

/** Options of the same category widen the search; different categories narrow it. */
class CategoryFilter(name: String, options: List<OptionFilter>) : Filter.Group<OptionFilter>(name, options)

private class SortOption(val name: String, val comparator: Comparator<ComicEvent>) {
    override fun toString() = "Orden: $name"
}

private val SORT_OPTIONS = arrayOf(
    SortOption("más populares", compareByDescending { it.popularity ?: 0 }),
    SortOption("más recientes", compareByDescending { it.year }),
    SortOption("más antiguos", compareBy { it.year }),
    SortOption("mejor puntuados", compareByDescending { it.score ?: 0.0 }),
    SortOption("más largos", compareByDescending { it.issueCount }),
    SortOption("nombre", compareBy { it.name }),
)

private class SortFilter : Filter.Select<SortOption>("Orden", SORT_OPTIONS)

fun buildFilterList(events: List<ComicEvent>): FilterList {
    val publishers = events.groupingBy { it.publisher }.eachCount().filterValues { it >= MIN_PUBLISHER_EVENTS }.keys
    val genres = events.flatMap { it.genres }.distinct()
    val characters = events.flatMap { it.characters }.groupingBy { it }.eachCount()
        .entries.sortedByDescending { it.value }.take(MAX_CHARACTERS).map { it.key }
    val decades = events.map { it.decade }.distinct().sortedDescending()

    return FilterList(
        category("Disponible", Availability.entries.map { it.label }) { event, label ->
            event.availability.label == label || (label == Availability.COLLECTED.label && event.isCollected)
        },
        category("Década", decades.map { "$it" }) { event, decade -> "${event.decade}" == decade },
        category("Editorial", publishers.sorted() + OTHER) { event, publisher ->
            event.publisher == publisher || (publisher == OTHER && event.publisher !in publishers)
        },
        category("Género", genres.sorted()) { event, genre -> genre in event.genres },
        category("Personaje", characters.sorted()) { event, character -> character in event.characters },
        category("Recepción", events.mapNotNull { it.reception }.distinct().sorted()) { event, reception ->
            event.reception == reception
        },
        category("Tono", events.map { it.tone }.distinct().sorted()) { event, tone -> event.tone == tone },
        SortFilter(),
    )
}

private const val OTHER = "otras"

private fun category(name: String, options: List<String>, matches: (ComicEvent, String) -> Boolean) =
    CategoryFilter(name, options.map { option -> OptionFilter(name, option) { matches(it, option) } })

fun applyFilters(events: List<ComicEvent>, filters: FilterList): List<ComicEvent> {
    val selected = filters.filterIsInstance<CategoryFilter>()
        .map { category -> category.state.filter { it.state } }
        .filter { it.isNotEmpty() }
    val sort = filters.filterIsInstance<SortFilter>().firstOrNull()?.state ?: 0
    return events.filter { event -> selected.all { options -> options.any { it.matches(event) } } }
        .sortedWith(SORT_OPTIONS[sort].comparator)
}
