package app.momiji.tv

import java.net.URI
import java.util.Locale

/** Credentials may follow a video only to the exact HTTPS origin that started playback. */
@ConsistentCopyVisibility
data class MediaOrigin private constructor(val host: String, val port: Int) {
    companion object {
        fun https(value: String?): MediaOrigin? {
            if (value.isNullOrBlank()) return null
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return null
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            val port = if (uri.port == -1) 443 else uri.port
            if (port !in 1..65535) return null
            return MediaOrigin(host, port)
        }
    }
}
