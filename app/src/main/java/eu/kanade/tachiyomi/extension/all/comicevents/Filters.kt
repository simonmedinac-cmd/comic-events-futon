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
class Option(category: String, option: String, val matches: (ComicEvent) -> Boolean) {
    val name = "$category: $option"
}

class Category(val name: String, val options: List<Option>)

private class OptionFilter(val option: Option) : Filter.CheckBox(option.name)

private class CategoryFilter(category: Category) :
    Filter.Group<OptionFilter>(category.name, category.options.map(::OptionFilter))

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

fun buildFilterList(events: List<ComicEvent>) = FilterList(categories(events).map(::CategoryFilter) + SortFilter())

fun categories(events: List<ComicEvent>): List<Category> {
    val publishers = events.groupingBy { it.publisher }.eachCount().filterValues { it >= MIN_PUBLISHER_EVENTS }.keys
    val genres = events.flatMap { it.genres }.distinct()
    val characters = events.flatMap { it.characters }.groupingBy { it }.eachCount()
        .entries.sortedByDescending { it.value }.take(MAX_CHARACTERS).map { it.key }
    val decades = events.map { it.decade }.distinct().sortedDescending()

    return listOf(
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
    )
}

private const val OTHER = "otras"

private fun category(name: String, options: List<String>, matches: (ComicEvent, String) -> Boolean) =
    Category(name, options.map { option -> Option(name, option) { matches(it, option) } })

fun applyFilters(events: List<ComicEvent>, filters: FilterList): List<ComicEvent> {
    val selected = filters.filterIsInstance<CategoryFilter>()
        .map { category -> category.state.filter { it.state }.map { it.option } }
    val sort = filters.filterIsInstance<SortFilter>().firstOrNull()?.state ?: 0
    return select(events, selected).sortedWith(SORT_OPTIONS[sort].comparator)
}

/** Options of the same category widen the search; different categories narrow it. */
fun select(events: List<ComicEvent>, selected: List<List<Option>>): List<ComicEvent> =
    events.filter { event -> selected.all { options -> options.isEmpty() || options.any { it.matches(event) } } }
