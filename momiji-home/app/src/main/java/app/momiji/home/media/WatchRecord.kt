package app.momiji.home.media

// Use the same boundaries on save and restore. A finished episode can still be replayed.
internal fun resumable(position: Long, duration: Long) =
    position >= 10_000 && duration - position > 30_000 && position * 100 < duration * 97

data class CinemaInfo(val series: String = "", val season: Int = 0, val episode: Int = 0,
    val year: String = "", val genre: String = "", val description: String = "") {
    val episodeLabel get() = listOfNotNull(
        season.takeIf { it > 0 }?.let { "Сезон $it" },
        episode.takeIf { it > 0 }?.let { "Серия $it" }
    ).joinToString(" · ")
    val line get() = listOf(episodeLabel, year, genre).filter(String::isNotBlank).joinToString("  ·  ")
}

data class WatchRecord(val id: String, val profileId: String, val title: String, val page: String,
    val position: Long, val duration: Long, val updated: Long, val completed: Boolean,
    val info: CinemaInfo = CinemaInfo(), val hasPoster: Boolean = false, val later: Boolean = false) {
    val contentId: String get() = id.substringAfter(':', "")
    val canRestore: Boolean get() = completed && resumable(position, duration)
}
