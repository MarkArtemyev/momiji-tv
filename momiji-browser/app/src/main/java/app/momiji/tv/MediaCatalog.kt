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
    data class Stream(val url: String, val referer: String?, val label: String, val mimeType: String? = null) {
        val contentId: String by lazy { PlaybackIdentity.id(url) }
    }
    private data class Entry(
        val stream: Stream, val family: String, val rank: Int, val seen: Long, val episode: String?,
        val requested: Boolean, val directSource: Stream?
    )
    private val streams = LinkedHashMap<String, Entry>()
    // Exact request URLs only. A DOM report, even for the same episode, is not evidence of a fetch.
    private val requests = LinkedHashMap<String, Boolean>()
    private var sequence = 0L

    @Synchronized fun clear() {
        streams.clear()
        requests.clear()
    }

    @Synchronized fun observedVideo(url: String): Boolean = requests[url] == true
    @Synchronized fun observedRequest(url: String): Boolean = requests.containsKey(url)

    /** The caller supplies only intercepted subresource GETs or explicit video sources (direct). */
    @Synchronized fun capture(
        url: String, headers: Map<String, String> = emptyMap(), direct: Boolean = false, mimeType: String? = null
    ) {
        if (url.length > 8192) return
        val uri = runCatching { URI(url) }.getOrNull() ?: return
        if ((uri.scheme != "https" && uri.scheme != "http") || uri.host.isNullOrBlank() || uri.rawUserInfo != null) return
        val path = uri.path.orEmpty().lowercase()
        val name = path.substringAfterLast('/')
        val extension = name.substringAfterLast('.', "")
        val video = !direct && headers.any { (key, value) ->
            key.equals("Sec-Fetch-Dest", true) && value.trim().equals("video", true)
        }
        val type = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val adaptive = when (type) {
            "application/vnd.apple.mpegurl", "application/x-mpegurl", "application/mpegurl",
            "audio/mpegurl", "audio/x-mpegurl", "video/x-mpegurl" -> HLS
            "application/dash+xml" -> DASH
            else -> when (extension) {
                "m3u8" -> HLS
                "mpd" -> DASH
                else -> null
            }
        }
        val file = fileTypes[extension]
        // An older WebView can omit Sec-Fetch-Dest on extensionless media. Keep evidence
        // of the GET for an already identified bookmark, without turning it into a candidate.
        if (!direct && adaptive == null && file == null && !video && type !in videoTypes) {
            if (url !in requests) requests[url] = false
            if (requests.size > 96) requests.remove(requests.keys.first())
            return
        }
        if (extension in excludedExtensions || preview.containsMatchIn(uri.host.lowercase() + path) ||
            excludedPath.containsMatchIn(path) || audioTrack.matches(name) || previewQuery.containsMatchIn(uri.rawQuery.orEmpty())) return
        if (adaptive == null && type.isNotEmpty() && type != "application/octet-stream" && type !in videoTypes) return

        val key = PlaybackIdentity.key(uri)
        val old = streams[key]
        val mime = adaptive ?: old?.directSource?.takeIf { it.url == url }?.mimeType ?: old?.stream?.mimeType
        val kind = when {
            mime == HLS -> "HLS"
            mime == DASH -> "DASH"
            else -> file ?: "Видео"
        }
        val referer = headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value
        val query = key.substringAfter('?', "")
        val contentQuery = query.split('&').filterNot { qualityParam.matches(it) }.joinToString("&")
        val rank = when {
            mime == HLS && (query != contentQuery || variant.containsMatchIn(path)) -> 2
            mime == DASH || mime == HLS && master.containsMatchIn(name) -> 0
            else -> 1
        }
        val fileName = uri.path.orEmpty().substringAfterLast('/').take(48)
        val label = when {
            rank == 0 -> "$kind · Автокачество · ${uri.host}"
            fileName.isEmpty() -> "$kind · ${uri.host}"
            else -> "$kind · ${uri.host} · $fileName"
        }
        val stream = Stream(url, referer ?: old?.stream?.referer, label, mime)
        if (!direct) {
            val previous = requests.remove(url)
            requests[url] = video || previous == true
            if (requests.size > 96) requests.remove(requests.keys.first())
            // A retry of an earlier signed request must not replace its fresh successor.
            if (previous != null && old?.requested == true && old.stream.url != url) return
        } else if (old?.requested == true && old.stream.url != url) {
            // The DOM may still report an old token. Honour it only when explicitly preferred.
            streams[key] = old.copy(directSource = stream)
            return
        }
        val directory = key.substringBefore('?').substringBeforeLast('/')
        val family = qualityDir.replace(directory, "") + "?" + contentQuery
        streams.remove(key)
        streams[key] = Entry(stream, family, rank, ++sequence, PlaybackIdentity.episodeLabel(uri),
            !direct || old?.requested == true, if (direct) stream else old?.directSource)
        if (streams.size > 32) {
            val victim = streams.entries.firstOrNull { it.value.rank == 2 && it.key != key }
            streams.remove(victim?.key ?: streams.keys.first())
        }
    }

    @Synchronized fun snapshot(preferredUrl: String? = null): List<Stream> {
        val preferred = preferredUrl?.takeIf { it.length <= 8192 }?.let {
            runCatching { PlaybackIdentity.key(URI(it)) }.getOrNull()
        }?.let(streams::get)
        val latest = streams.values.groupBy { it.family }.mapValues { (_, entries) -> entries.maxOf { it.seen } }
        val ordered = streams.values.sortedWith(compareByDescending<Entry> { it === preferred }
            .thenByDescending { latest[it.family] ?: 0 }.thenBy { it.rank }.thenByDescending { it.seen })
        // Keep alternate renditions available without burying distinct episodes or sources.
        val primary = mutableSetOf<String>()
        val (first, variants) = ordered.partition { primary.add(it.family) || it.rank != 2 }
        val masters = ordered.filter { it.rank == 0 }.mapTo(mutableSetOf()) { it.family }
        val alternates = mutableSetOf<String>()
        val visible = (first + variants.filter { it.family !in masters || alternates.add(it.family) }).take(12).map { entry ->
            val exact = entry.directSource
            if (entry === preferred && exact != null && exact.url == preferredUrl && entry.stream.url != preferredUrl)
                entry.copy(stream = exact)
            else entry
        }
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

    private companion object {
        const val HLS = "application/x-mpegURL"
        const val DASH = "application/dash+xml"
        val fileTypes = mapOf("mp4" to "MP4", "m4v" to "MP4", "webm" to "WebM", "mkv" to "MKV", "mov" to "MOV")
        val videoTypes = setOf("video/mp4", "video/webm", "video/x-matroska", "video/quicktime", "video/x-m4v")
        val excludedExtensions = setOf("ts", "m4s", "cmfv", "cmfa", "m4a", "aac", "mp3", "opus", "ogg", "wav",
            "flac", "weba", "ac3", "ec3", "vtt", "srt", "ttml", "jpg", "jpeg", "png", "gif", "webp", "avif")
        val preview = Regex("""(?:^|[/_.-])(?:ads?|advert(?:s|ising|isement)?|(?:pre|mid|post)-?roll|teasers?|trailers?|previews?|thumb(?:nail)?s?|sprites?|promo|video-background|background-video)(?=$|[/_.-])""")
        val previewQuery = Regex("""(?:^|&)(?:type|kind|mode)=(?:ad|preview|teaser|trailer|thumbnail)(?:&|$)""", RegexOption.IGNORE_CASE)
        val excludedPath = Regex("""(?:^|[/_.-])(?:muted|audio|iframes?|init|seg(?:ment)?s?\d*|chunks?\d*)(?=$|[/_.-])""")
        val audioTrack = Regex("""(?:index|playlist)[-_]f\d+[-_]a\d+\.m3u8""")
        val master = Regex("""(?:^|[_.-])(?:master|multivariant)(?=$|[_.-])""")
        val variant = Regex("""(?:^|[/_.-])(?:(?:index|playlist)[-_]f\d+|chunklist|variant[-_]?\d+|\d{3,4}p)(?=$|[/_.-])""")
        val qualityDir = Regex("""/\d{3,4}p$""", RegexOption.IGNORE_CASE)
        val qualityParam = Regex("""(?:quality|height|bitrate)=\d{2,9}[pk]?""", RegexOption.IGNORE_CASE)
    }
}
