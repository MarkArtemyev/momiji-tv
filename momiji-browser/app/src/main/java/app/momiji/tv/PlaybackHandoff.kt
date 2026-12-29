package app.momiji.tv

/** Do not apply an advert's timestamp to the episode selected for native playback. */
object PlaybackHandoff {
    const val MIN_PROGRESS_MS = 10_000L

    fun sameDuration(first: Long, second: Long) =
        first > 0 && second > 0 && kotlin.math.abs(first - second) <= 5_000

    fun position(positionMs: Long, webDurationMs: Long, nativeDurationMs: Long): Long? {
        if (positionMs < 0 || !sameDuration(webDurationMs, nativeDurationMs)) return null
        return positionMs.takeIf { it < nativeDurationMs }
    }

    /** A signed URL can rotate while the stream picker is open. Prefer the exact URL,
     *  then its stable identity. A different active video is never a usable fallback. */
    fun <T : Any> point(stream: String, active: T?, positions: List<T>, source: (T) -> String): T? {
        val candidates = listOfNotNull(active) + positions
        candidates.firstOrNull { source(it) == stream }?.let { return it }
        val selected = PlaybackIdentity.id(stream)
        candidates.firstOrNull {
            val url = source(it)
            url.isNotBlank() && PlaybackIdentity.id(url) == selected
        }?.let { return it }
        return active?.takeIf { source(it).isBlank() && positions.isEmpty() }
    }

    /** A loaded video commonly reports 0 or a few seconds while the viewer opens the menu.
     *  A matching, advancing web player may move us forward. Rewinding is explicit in the player. */
    fun start(savedMs: Long, nativeDurationMs: Long, fromHome: Boolean, stream: String,
        webSource: String?, choices: Int, webMs: Long, webDurationMs: Long): Long {
        val saved = savedMs.takeIf { it > 0 && it < nativeDurationMs } ?: 0L
        if (fromHome && saved > 0) return saved
        val web = position(webMs, webDurationMs, nativeDurationMs) ?: return saved
        if (web <= saved || (saved > 0 && web < MIN_PROGRESS_MS)) return saved
        val matches = if (webSource.isNullOrBlank()) choices == 1
            else webSource == stream || PlaybackIdentity.id(webSource) == PlaybackIdentity.id(stream)
        return if (matches) web else saved
    }

    // An initial seek or a failed start can report zero. Only an explicit rewind may erase a bookmark.
    fun shouldSave(positionMs: Long, rewound: Boolean) = positionMs >= MIN_PROGRESS_MS || rewound
}
