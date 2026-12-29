package app.momiji.tv

import java.net.URI
import java.security.MessageDigest

/** One identity for catalog entries, standalone progress and the Home companion. */
object PlaybackIdentity {
    // Preserve unknown query fields. Different seasons or episodes often share a path.
    private val signingFields = setOf("token", "signature", "sig", "expires", "policy", "key-pair-id",
        "x-amz-algorithm", "x-amz-credential", "x-amz-date", "x-amz-expires", "x-amz-signedheaders",
        "x-amz-security-token", "x-amz-signature")
    private val episodeParam = Regex("(?:episode|ep)=([0-9]{1,6})", RegexOption.IGNORE_CASE)
    private val seasonParam = Regex("season=([0-9]{1,6})", RegexOption.IGNORE_CASE)

    fun key(uri: URI): String {
        val path = "${uri.scheme}://${uri.rawAuthority}${uri.rawPath}"
        val query = uri.rawQuery?.split('&').orEmpty().filterNot {
            it.substringBefore('=').lowercase() in signingFields
        }
        return if (query.isEmpty()) path else path + "?" + query.joinToString("&")
    }

    // Neither the original media URL nor its query is sent to Home.
    fun id(url: String): String {
        val key = runCatching { key(URI(url)) }.getOrDefault(url)
        return MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun episodeLabel(uri: URI): String? {
        val query = uri.rawQuery?.split('&') ?: return null
        fun number(regex: Regex) = query.firstNotNullOfOrNull { regex.matchEntire(it)?.groupValues?.get(1)?.toInt() }
        val episode = number(episodeParam) ?: return null
        return number(seasonParam)?.let { "Сезон $it · Эпизод $episode" } ?: "Эпизод $episode"
    }
}

/** Keeps only streams seen in this page, never video segments or signed URLs on disk. */
class MediaCatalog {
    data class Stream(val url: String, val referer: String?, val label: String) {
        val contentId: String by lazy { PlaybackIdentity.id(url) }
    }
    private data class Entry(val stream: Stream, val family: String, val rank: Int, val seen: Long, val episode: String?)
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
        val key = PlaybackIdentity.key(uri)
        val family = key.substringBefore('?').substringBeforeLast('/')
        val old = streams.remove(key)
        val label = if (rank == 0) "$kind · Автокачество · ${uri.host}" else "$kind · ${uri.host} · ${uri.path.orEmpty().substringAfterLast('/').take(48)}"
        val episode = PlaybackIdentity.episodeLabel(uri)
        streams[key] = Entry(Stream(url, referer ?: old?.stream?.referer, label), family, rank, ++sequence, episode)
        while (streams.size > 32) streams.remove(streams.keys.first())
    }

    @Synchronized fun snapshot(): List<Stream> {
        val latest = streams.values.groupBy { it.family }.mapValues { (_, entries) -> entries.maxOf { it.seen } }
        val visible = streams.values.sortedWith(compareByDescending<Entry> { latest[it.family] ?: 0 }
            .thenBy { it.rank }.thenByDescending { it.seen }).take(12)
        val baseCounts = visible.groupingBy { it.stream.label }.eachCount()
        val choices = visible.map { entry ->
            val stream = entry.stream
            if (entry.episode != null && baseCounts.getValue(stream.label) > 1)
                stream.copy(label = "${entry.episode} · ${stream.label}")
            else stream
        }
        val counts = choices.groupingBy { it.label }.eachCount()
        val ordinals = mutableMapOf<String, Int>()
        return choices.map { stream ->
            if (counts.getValue(stream.label) == 1) return@map stream
            val number = ordinals.getOrDefault(stream.label, 0) + 1
            ordinals[stream.label] = number
            stream.copy(label = "Поток $number · ${stream.label}")
        }
    }
}
