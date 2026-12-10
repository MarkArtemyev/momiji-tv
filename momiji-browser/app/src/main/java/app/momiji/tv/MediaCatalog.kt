package app.momiji.tv

import java.net.URI

/** Keeps only streams seen in this page, never video segments or signed URLs on disk. */
class MediaCatalog {
    data class Stream(val url: String, val referer: String?, val label: String)
    private data class Entry(val stream: Stream, val family: String, val rank: Int, val seen: Long)
    private val streams = LinkedHashMap<String, Entry>()
    private var sequence = 0L

    @Synchronized fun clear() = streams.clear()

    @Synchronized fun capture(url: String, headers: Map<String, String> = emptyMap(), direct: Boolean = false) {
        val uri = runCatching { URI(url) }.getOrNull() ?: return
        if (url.length > 8192 || uri.scheme !in setOf("https", "http") || uri.host.isNullOrBlank()) return
        val path = uri.path.orEmpty().lowercase()
        val kind = when {
            path.endsWith(".m3u8") -> "HLS"
            path.endsWith(".mpd") -> "DASH"
            path.endsWith(".mp4") || path.endsWith(".m4v") -> "MP4"
            path.endsWith(".webm") -> "WebM"
            direct -> "Видео"
            else -> return
        }
        val referer = headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value
        val name = path.substringAfterLast('/')
        val rank = when {
            kind == "DASH" || kind == "HLS" && (name.contains("master") || name.contains("multivariant")) -> 0
            kind == "HLS" && Regex("(?:index|playlist)[-_]f\\d.*").matches(name) -> 2
            else -> 1
        }
        val pathKey = "${uri.scheme}://${uri.rawAuthority}${uri.rawPath}"
        val family = pathKey.substringBeforeLast('/')
        // Only known signing fields rotate independently of the selected content.
        val contentQuery = uri.rawQuery?.split('&').orEmpty().filterNot {
            it.substringBefore('=').lowercase() in signingFields
        }
        val key = if (contentQuery.isEmpty()) pathKey else pathKey + "?" + contentQuery.joinToString("&")
        val old = streams.remove(key)
        val label = if (rank == 0) "$kind · Автокачество · ${uri.host}" else "$kind · ${uri.host} · ${uri.path.orEmpty().substringAfterLast('/').take(48)}"
        streams[key] = Entry(Stream(url, referer ?: old?.stream?.referer, label), family, rank, ++sequence)
        while (streams.size > 32) streams.remove(streams.keys.first())
    }

    @Synchronized fun snapshot(): List<Stream> {
        val latest = streams.values.groupBy { it.family }.mapValues { (_, entries) -> entries.maxOf { it.seen } }
        return streams.values.sortedWith(compareByDescending<Entry> { latest[it.family] ?: 0 }
            .thenBy { it.rank }.thenByDescending { it.seen }).take(12).map { it.stream }
    }

    private companion object {
        val signingFields = setOf("token", "signature", "sig", "expires", "policy", "key-pair-id")
    }
}
