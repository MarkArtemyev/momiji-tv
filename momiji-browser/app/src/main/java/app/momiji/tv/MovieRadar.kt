package app.momiji.tv

/**
 * A network request alone can belong to an ad, a thumbnail, or a prefetched episode.
 * Only an exact match for the player that is visibly advancing can interrupt the user.
 * Keep this state local to one document and never persist stream addresses.
 */
class MovieRadar {
    data class Video(
        val source: String,
        val duration: Double,
        val position: Double,
        val area: Double,
        val playing: Boolean,
        val eligible: Boolean,
        val confident: Boolean,
        val userSelected: Boolean,
        val protectedContent: Boolean
    ) {
        fun matches(url: String) = !protectedContent && eligible && confident && source == url &&
            source.isNotEmpty() && area in 0.12..1.0 && duration in 300.0..604800.0 &&
            position >= 0 && position < duration
    }

    enum class Action { NONE, OFFER, START }

    private var previous: Video? = null
    private var sampledAt = 0L
    private var inputAt: Long? = null
    private val handled = linkedSetOf<String>()

    fun reset() {
        suspendSampling()
        handled.clear()
    }

    fun suspendSampling() {
        previous = null
        inputAt = null
    }

    fun interacted(now: Long) { inputAt = now }

    // Home authorization may arrive after the ordinary offer has already disappeared.
    fun reconsider(contentId: String) {
        if (handled.remove(contentId)) suspendSampling()
    }

    fun handled(stream: MediaCatalog.Stream) {
        handled.add(stream.contentId)
        if (handled.size > 32) handled.remove(handled.first())
    }

    fun sample(video: Video?, stream: MediaCatalog.Stream?, now: Long, auto: Boolean, observed: Boolean): Action {
        val last = previous
        val elapsed = now - sampledAt
        sampledAt = now
        previous = video
        if (video == null || stream == null || !video.matches(stream.url) || !video.playing ||
            last == null || !last.matches(stream.url) || !last.playing || elapsed !in 600..6500 ||
            kotlin.math.abs(last.duration - video.duration) > 2 ||
            video.position - last.position !in 0.2..(elapsed * 0.004 + 1) ||
            stream.contentId in handled) return Action.NONE

        // Consume the decision only when the offer is shown or the player actually opens.
        // A fresh WebView report can invalidate a pending handoff before either happens.
        // Page reports are untrusted. Automatic switching also needs a recent device
        // action and the exact media GET observed by WebView, never just a DOM URL.
        val recentInput = inputAt?.let { now - it in 0..12000 } == true
        return if (auto && recentInput && video.userSelected && observed) Action.START else Action.OFFER
    }
}
