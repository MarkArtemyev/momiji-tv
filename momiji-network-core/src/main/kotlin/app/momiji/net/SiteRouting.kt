package app.momiji.net

import java.net.IDN
import java.util.Locale

/** Host-only routing, shared by the proxy and its settings. No DNS, IP geolocation or network I/O. */
object SiteRouting {
    // Never match all of google.com, googleapis.com, googleusercontent.com or ggpht.com.
    private val youtube = setOf(
        "youtube.com", "youtube-nocookie.com", "youtu.be", "yt.be", "youtubekids.com", "youtubeeducation.com",
        "youtube.ru", "youtube.co.uk", "youtube.de", "youtube.fr", "youtube.jp", "youtube.es",
        "googlevideo.com", "ytimg.com", "yt3.ggpht.com", "yt4.ggpht.com", "yt3.googleusercontent.com",
        "youtube.googleapis.com", "youtubei.googleapis.com", "youtubeembeddedplayer.googleapis.com",
        "youtubeclients.googleapis.com", "youtube.l.google.com", "youtube-ui.l.google.com", "ytimg.l.google.com"
    )

    // Deliberately finite. A Cyrillic label alone doesn't establish the site's country.
    private val russian = setOf(
        "ru", "su", "moscow", "tatar", "yandex",
        "xn--p1ai", "xn--p1acf", "xn--80adxhks", "xn--d1acj3b", // рф, рус, москва, дети
        "yandex.com", "yandex.net", "yandex.st", "yastatic.net", "yadi.sk", "yandex.cloud", "yandexcloud.net",
        "vk.com", "vk.me", "vk.cc", "vk.team", "vk.company", "vkvideo.live", "userapi.com", "vk-cdn.net",
        "vkuser.net", "vkuseraudio.net", "vkuservideo.net", "vkuserlive.net", "mycdn.me",
        "vkuseraudio.com", "vkuservideo.com", "vkuserlive.com",
        "ozon.com", "ozonusercontent.com", "ozon.tech", "ozon.travel", "wbstatic.net", "wildberries.com",
        "avito.st", "okko.tv", "premier.one", "tass.com", "rt.com", "sputniknews.com"
    )
    private val localNames = setOf("localhost", "local", "localdomain", "lan", "home", "home.arpa", "internal")

    /** Accept a host, including a bracketed IPv6 literal. Reject URL, authority and wildcard syntax. */
    fun normalize(host: String): String {
        val value = host.trim()
        if (value.isEmpty() || value.length > 1024) return ""
        if (':' in value) return ipv6(value.removeSurrounding("[", "]").lowercase(Locale.ROOT))
        val ascii = try {
            IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT).removeSuffix(".")
        } catch (_: IllegalArgumentException) { return "" }
        if (ascii.length !in 1..253 || ascii.endsWith('.')) return ""
        if (ascii.all { it == '.' || it in '0'..'9' }) return ipv4(ascii)?.joinToString(".") ?: ""
        return ascii
    }

    fun isYouTube(host: String): Boolean = matches(normalize(host), youtube)
    fun isRussian(host: String): Boolean = matches(normalize(host), russian)
    fun isLocal(host: String): Boolean = local(normalize(host))

    fun useTunnel(host: String, scope: String, direct: Set<String> = emptySet()): Boolean {
        val name = normalize(host)
        if (name.isEmpty()) return false
        if (direct.isNotEmpty() && excluded(name, direct)) return false
        return when (scope) {
            "ALL" -> true // Retain the original proxy behaviour, including local destinations.
            "YOUTUBE" -> matches(name, youtube)
            "EXCEPT_RU" -> !local(name) && !matches(name, russian)
            else -> false
        }
    }

    private fun excluded(name: String, direct: Set<String>): Boolean {
        if (name in direct) return true
        val address = isAddress(name)
        for (entry in direct) {
            // NetworkConfig supplies canonical hosts. Avoid IDN conversion on every request
            // for those entries, while still accepting human-entered exceptions here.
            val suffix = if (!address && !entry.endsWith('.') &&
                entry.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.' }
            ) entry else normalize(entry)
            if (suffix.isEmpty()) continue
            if (name == suffix) return true
            val boundary = name.length - suffix.length - 1
            if (!address && boundary > 0 && name[boundary] == '.' && name.endsWith(suffix) && !isAddress(suffix))
                return true
        }
        return false
    }

    private fun matches(name: String, domains: Set<String>): Boolean {
        var suffix = name
        while (suffix.isNotEmpty()) {
            if (suffix in domains) return true
            val dot = suffix.indexOf('.')
            if (dot == -1) break
            suffix = suffix.substring(dot + 1)
        }
        return false
    }

    private fun isAddress(name: String) = ':' in name || name.all { it == '.' || it in '0'..'9' }

    private fun local(name: String): Boolean {
        if (name.isEmpty()) return false
        if (':' in name) {
            val prefix = name.substringBefore(':').toIntOrNull(16) ?: 0
            return name == "::" || name == "::1" || prefix in 0xfc00..0xfdff ||
                prefix in 0xfe80..0xfebf || prefix in 0xff00..0xffff
        }
        if (!isAddress(name)) return '.' !in name || matches(name, localNames)
        val first = name.substringBefore('.').toInt()
        val second = name.substringAfter('.').substringBefore('.').toInt()
        return first == 0 || first == 10 || first == 127 || first >= 224 ||
            first == 100 && second in 64..127 || first == 169 && second == 254 ||
            first == 172 && second in 16..31 || first == 192 && second == 168
    }

    private fun ipv4(text: String): List<Int>? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        return parts.map { part ->
            if (part.length !in 1..3 || part.any { it !in '0'..'9' }) return null
            part.toInt().takeIf { it <= 255 } ?: return null
        }
    }

    // Parse numeric literals ourselves. Calling InetAddress.getByName on untrusted input can cause a lookup.
    private fun ipv6(text: String): String {
        val zone = text.substringAfter('%', "")
        if ('%' in text && (zone.isEmpty() || zone.any { !it.isLetterOrDigit() && it !in "_.-" })) return ""
        var address = text.substringBefore('%')
        if (address.length !in 2..45 || address.any { it !in "0123456789abcdef:." }) return ""
        if ('.' in address) {
            val bytes = ipv4(address.substringAfterLast(':')) ?: return ""
            val high = bytes[0] * 256 + bytes[1]
            val low = bytes[2] * 256 + bytes[3]
            address = address.substringBeforeLast(':') + ":" + high.toString(16) + ":" + low.toString(16)
        }
        val halves = address.split("::")
        if (halves.size > 2) return ""
        fun groups(part: String) = if (part.isEmpty()) emptyList() else part.split(':')
        val left = groups(halves.first())
        val right = groups(halves.getOrNull(1).orEmpty())
        val missing = 8 - left.size - right.size
        if (halves.size == 1 && missing != 0 || halves.size == 2 && missing < 1) return ""
        val values = (left + List(missing) { "0" } + right).map {
            if (it.length !in 1..4) return ""
            it.toInt(16)
        }
        // Equate IPv4-mapped IPv6 with the IPv4 address for LAN detection and user exceptions.
        if (values.take(5).all { it == 0 } && values[5] == 0xffff)
            return "${values[6] / 256}.${values[6] % 256}.${values[7] / 256}.${values[7] % 256}"
        if (values.take(7).all { it == 0 }) return if (values[7] == 0) "::" else "::${values[7].toString(16)}"
        return values.joinToString(":") { it.toString(16) }
    }
}
