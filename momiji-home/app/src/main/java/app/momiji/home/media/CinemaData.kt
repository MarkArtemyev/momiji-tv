package app.momiji.home.media

import android.content.ContentValues
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.SystemClock
import org.json.JSONObject
import java.util.UUID

/** A one-use grant ties a real Home card press to the exact page, episode and active profile.
 * Losing the Home process simply leaves manual page playback available. */
object CinemaLaunch {
    private data class Request(val token: String, val profile: String, val url: String, val content: String, val at: Long)
    private var pending: Request? = null
    @Synchronized fun issue(record: WatchRecord): String {
        val token = UUID.randomUUID().toString()
        pending = Request(token, record.profileId, record.page, record.contentId, SystemClock.elapsedRealtime())
        return token
    }
    @Synchronized fun accept(token: String?, profile: String, url: String, content: String): Boolean {
        val target = pending ?: return false
        if (token != target.token) return false
        pending = null
        return SystemClock.elapsedRealtime() - target.at in 0..45_000 && target.profile == profile &&
            target.url == url && target.content == content
    }
}

internal object CinemaData {
    fun write(values: ContentValues, bundle: Bundle?) {
        bundle ?: return
        val json = JSONObject()
        fun field(name: String, limit: Int) {
            val text = bundle.getString(name).orEmpty().take(limit).filterNot(Char::isISOControl).trim()
            if (text.isNotBlank()) json.put(name, text)
        }
        field("series", 100)
        field("year", 4)
        field("genre", 70)
        field("description", 340)
        for (name in listOf("season","episode")) {
            val n = bundle.getInt(name)
            if (n in 1..99999) json.put(name,n)
        }
        if (json.length() > 0) values.put("meta", json.toString())
        val bytes = bundle.getByteArray("art")?.takeIf { it.size in 64..65536 } ?: return
        val probe = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, probe)
        if (probe.outWidth in 64..720 && probe.outHeight in 64..600 && probe.outMimeType == "image/jpeg")
            values.put("art", bytes)
    }

    fun read(raw: String?): CinemaInfo {
        if (raw.isNullOrEmpty()) return CinemaInfo()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return CinemaInfo()
        return CinemaInfo(obj.optString("series"), obj.optInt("season"), obj.optInt("episode"),
            obj.optString("year"), obj.optString("genre"), obj.optString("description"))
    }
}
