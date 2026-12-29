package app.momiji.tv

import java.net.URI

/** The site can nominate another episode. It cannot nominate a different origin or a stream to launch. */
data class CinemaRoute(val page: String, val content: String, val series: String = "",
                       val season: Int = 0, val episode: Int = 0) {
    fun matches(url: String?, id: String, name: String, seasonNumber: Int, episodeNumber: Int): Boolean {
        if (page != url || id.isEmpty()) return false
        if (content.isNotEmpty()) return id == content
        return episode > 0 && episode == episodeNumber && season == seasonNumber &&
            series.isNotBlank() && series.equals(name.trim(), ignoreCase = true)
    }

    /** WebView can replay a cached file without issuing another subresource GET.
     * A confirmed Home press may reuse only the exact, unmodified same-origin address.
     * A new episode has no saved identity and always needs a video request. */
    fun allowsSource(stream: MediaCatalog.Stream, catalog: MediaCatalog): Boolean {
        if (content.isEmpty()) return catalog.observedVideo(stream.url)
        if (content != stream.contentId) return false
        if (catalog.observedRequest(stream.url)) return true
        val source = runCatching { URI(stream.url) }.getOrNull() ?: return false
        val document = runCatching { URI(page) }.getOrNull() ?: return false
        return source.scheme in setOf("https", "http") && source.scheme == document.scheme &&
            source.rawUserInfo == null && !source.host.isNullOrBlank() &&
            source.host.equals(document.host, true) && source.port == document.port &&
            PlaybackIdentity.key(source) == stream.url
    }

    companion object {
        fun next(from: String, target: String, series: String, season: Int, episode: Int): CinemaRoute? {
            if (series.isBlank() || series.length > 100 || season !in 0..999 || episode !in 1..99998 ||
                target.length !in 1..4096 || target.any(Char::isISOControl)) return null
            val page = runCatching { URI(from) }.getOrNull() ?: return null
            val dest = runCatching { URI(target) }.getOrNull() ?: return null
            if (dest.scheme !in setOf("https","http") || page.scheme != dest.scheme || dest.userInfo != null ||
                dest.host.isNullOrBlank() || !dest.host.equals(page.host, true) || page.port != dest.port ||
                from.substringBefore('#') == target.substringBefore('#')) return null
            return CinemaRoute(target, "", series.trim(), season, episode + 1)
        }
    }
}
