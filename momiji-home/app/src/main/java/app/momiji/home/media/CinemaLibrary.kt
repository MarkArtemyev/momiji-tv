package app.momiji.home.media

import java.net.URI
import java.util.Locale

/** Local view of one profile's playback history. Never include page paths or queries in search. */
class CinemaLibrary(val profileId: String, records: List<WatchRecord>) {
    enum class Section(val title: String) {
        ALL("Все"), CONTINUE("Досмотреть"), WATCHED("Просмотрено"), LATER("На потом")
    }

    data class Item(val record: WatchRecord, val site: String) {
        private val index = normalized(listOf(record.title, site, record.info.series, record.info.line).joinToString(" "))
        val title: String get() = if (record.info.series.isBlank() || record.info.episode == 0) record.title
            else record.info.series + "  ·  " + record.info.episodeLabel
        fun matches(words: List<String>) = words.all { it in index }
        val progress: Float get() = if (record.completed) 1f else
            (record.position.toFloat() / record.duration.coerceAtLeast(1)).coerceIn(0f, 1f)
        val subtitle: String get() = when {
            record.later -> "Смотреть позже"
            record.completed -> "Просмотрено  ·  " + durationLabel(record.duration)
            else -> "Осталось " + durationLabel(record.duration - record.position)
        }
    }

    val recent = records.asSequence().filter { it.profileId == profileId && (it.duration > 0 || it.later) }
        .distinctBy { it.id }.take(200).map { record ->
            val host = runCatching { URI(record.page).host }.getOrNull()?.lowercase(Locale.ROOT)
                ?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: "Momiji"
            Item(record, host)
        }.toList()
    val continuing = recent.filterNot { it.record.completed || it.record.later }
    val watched = recent.filter { it.record.completed }
    val later = recent.filter { it.record.later }

    // A pair of unrelated sites may publish different shows with the same translated name.
    val shows = recent.filter { it.record.info.episode > 0 && it.record.info.series.isNotBlank() }
        .groupBy { normalized(it.record.info.series) to it.site }.values.map { episodes ->
            episodes.sortedWith(compareBy({ it.record.info.season }, { it.record.info.episode }))
        }

    fun find(section: Section = Section.ALL, query: String = ""): List<Item> {
        val source = when (section) {
            Section.ALL -> recent
            Section.CONTINUE -> continuing
            Section.WATCHED -> watched
            Section.LATER -> later
        }
        val words = normalized(query.take(120)).split(whitespace).filter { it.isNotEmpty() }
        return if (words.isEmpty()) source else source.filter { it.matches(words) }
    }

    companion object {
        private val whitespace = Regex("\\s+")
        private fun normalized(text: String) = text.lowercase(Locale.ROOT).replace('ё', 'е')
        fun durationLabel(ms: Long): String {
            val minutes = (ms.coerceAtLeast(0) + 59999) / 60000
            return when {
                minutes == 0L -> "0 мин"
                minutes < 60 -> "$minutes мин"
                minutes % 60 == 0L -> "${minutes / 60} ч"
                else -> "${minutes / 60} ч ${minutes % 60} мин"
            }
        }
    }
}
