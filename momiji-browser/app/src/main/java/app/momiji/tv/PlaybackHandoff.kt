package app.momiji.tv

/** Do not apply an advert's timestamp to the episode selected for native playback. */
object PlaybackHandoff {
    fun position(positionMs: Long, webDurationMs: Long, nativeDurationMs: Long): Long? {
        if (positionMs < 0 || webDurationMs <= 0 || nativeDurationMs <= 0) return null
        if (kotlin.math.abs(webDurationMs - nativeDurationMs) > 5_000) return null
        return positionMs.takeIf { it < nativeDurationMs }
    }
}
