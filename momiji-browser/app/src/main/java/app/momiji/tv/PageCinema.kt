package app.momiji.tv

import android.os.Bundle
import android.util.Base64
import org.json.JSONObject

internal object PageCinema {
    fun details(data: JSONObject?): Bundle = Bundle().apply {
        if (data == null) return@apply
        fun field(name: String, max: Int) {
            val text = data.optString(name).take(max).filterNot(Char::isISOControl).trim()
            if (text.isNotEmpty()) putString(name,text)
        }
        field("series",100)
        field("year",4)
        field("genre",70)
        field("description",340)
        for (name in listOf("season","episode")) data.optInt(name).takeIf { it in 1..99999 }?.let { putInt(name,it) }
        val src = data.optString("art")
        if (src.length in 64..86000 && src.startsWith("data:image/jpeg;base64,")) {
            runCatching { Base64.decode(src.substringAfter(','),Base64.NO_WRAP) }.getOrNull()
                ?.takeIf { it.size <= 65536 }?.let { putByteArray("art",it) }
        }
    }

    fun next(page: String, data: JSONObject?): CinemaRoute? {
        if (data == null || data.optBoolean("exclude")) return null
        return CinemaRoute.next(page, data.optString("next"), data.optString("series"),
            data.optInt("season"), data.optInt("episode"))
    }

    fun title(data: JSONObject?, fallback: String) = data?.optString("title")?.trim()?.take(160)
        ?.takeIf { it.isNotBlank() && !it.startsWith("http", true) } ?: fallback
}
