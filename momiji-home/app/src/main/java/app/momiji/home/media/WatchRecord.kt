package app.momiji.home.media

// Use the same boundaries on save and restore. A finished episode can still be replayed.
internal fun resumable(position: Long, duration: Long) =
    position >= 10_000 && duration - position > 30_000 && position * 100 < duration * 97

data class WatchRecord(val id: String, val profileId: String, val title: String, val page: String,
    val position: Long, val duration: Long, val updated: Long, val completed: Boolean) {
    val contentId: String get() = id.substringAfter(':', "")
    val canRestore: Boolean get() = completed && resumable(position, duration)
}
