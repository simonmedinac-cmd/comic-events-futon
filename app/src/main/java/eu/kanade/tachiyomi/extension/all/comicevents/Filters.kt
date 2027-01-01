package eu.kanade.tachiyomi.extension.all.comicevents

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList

class PublisherFilter(publishers: List<String>) : Filter.Select<String>(
    "Editorial",
    arrayOf("Todas", *publishers.toTypedArray())
)

class GenreFilter(genres: List<String>) : Filter.Select<String>(
    "Género",
    arrayOf("Todos", *genres.toTypedArray())
)

class ToneFilter : Filter.Select<String>(
    "Tono",
    arrayOf("Todos", "Light", "Adventure", "Dark", "Epic")
)

class SortFilter : Filter.Select<String>(
    "Ordenar por",
    arrayOf("Popularidad", "Puntuación", "Año (reciente)", "Año (antiguo)", "Nombre", "Números")
)

class ReceptionFilter : Filter.Select<String>(
    "Recepción",
    arrayOf("Todas", "Acclaimed", "Well received", "Mixed", "Poorly received")
)

fun buildFilterList(events: List<ComicEvent>): FilterList {
    val publishers = events.map { it.publisher }.distinct().sorted()
    val genres = events.flatMap { it.genres }.distinct().sorted()
    return FilterList(
        SortFilter(),
        PublisherFilter(publishers),
        GenreFilter(genres),
        ToneFilter(),
        ReceptionFilter()
    )
}

fun applyFilters(events: List<ComicEvent>, filters: FilterList): List<ComicEvent> {
    var result = events

    for (filter in filters) {
        when (filter) {
            is PublisherFilter -> {
                if (filter.state > 0) {
                    val selected = filter.values[filter.state]
                    result = result.filter { it.publisher == selected }
                }
            }
            is GenreFilter -> {
                if (filter.state > 0) {
                    val selected = filter.values[filter.state]
                    result = result.filter { selected in it.genres }
                }
            }
            is ToneFilter -> {
                if (filter.state > 0) {
                    val selected = filter.values[filter.state]
                    result = result.filter { it.tone == selected }
                }
            }
            is ReceptionFilter -> {
                if (filter.state > 0) {
                    val selected = filter.values[filter.state]
                    result = result.filter { it.reception == selected }
                }
            }
            is SortFilter -> {
                result = when (filter.state) {
                    0 -> result.sortedByDescending { it.popularity ?: 0 }
                    1 -> result.sortedByDescending { it.score ?: 0.0 }
                    2 -> result.sortedByDescending { it.year }
                    3 -> result.sortedBy { it.year }
                    4 -> result.sortedBy { it.name }
                    5 -> result.sortedByDescending { it.issueCount }
                    else -> result
                }
            }
            else -> {}
        }
    }

    return result
}
