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
