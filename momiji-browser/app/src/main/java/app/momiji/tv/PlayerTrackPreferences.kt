package app.momiji.tv

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import app.momiji.tv.PlayerPreferencePolicy.Hint
import app.momiji.tv.PlayerPreferencePolicy.Kind
import org.json.JSONObject

/** Owned by one player activity, after its Home profile was resolved. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerTrackPreferences(context: Context, private val site: String?) {
    private val prefs = context.getSharedPreferences("player_tracks", Context.MODE_PRIVATE)
    private fun library() = runCatching { JSONObject(prefs.getString("sites", "{}").orEmpty()) }.getOrElse { JSONObject() }
    private val desired = mutableMapOf<Kind, Hint>()

    init {
        val data = site?.let { library().optJSONObject(it) }
        for (kind in Kind.entries) {
            val item = data?.optJSONObject(kind.name) ?: continue
            val key = item.optString("key")
            if (key.isNotBlank()) desired[kind] = Hint(key, item.optInt("rate").coerceAtLeast(0), item.optInt("fps").coerceIn(0, 1000))
        }
    }

    private fun persist() {
        val key = site ?: return
        val all = library()
        if (desired.isEmpty()) all.remove(key) else {
            val value = JSONObject().put("at", System.currentTimeMillis())
            for ((kind, hint) in desired) value.put(kind.name, JSONObject()
                .put("key", hint.key).put("rate", hint.bitrate).put("fps", hint.fps))
            all.put(key, value)
            all.keys().asSequence().filterNot { it == key }.sortedByDescending {
                all.optJSONObject(it)?.optLong("at") ?: 0L
            }.drop(127).toList().forEach { all.remove(it) }
        }
        prefs.edit().putString("sites", all.toString()).apply()
    }

    private val Kind.type: Int get() = when (this) {
        Kind.VIDEO -> C.TRACK_TYPE_VIDEO
        Kind.AUDIO -> C.TRACK_TYPE_AUDIO
        Kind.TEXT -> C.TRACK_TYPE_TEXT
    }

    data class Choice(val group: Tracks.Group, val index: Int, val format: Format, val hint: Hint?) {
        fun asOverride() = TrackSelectionOverride(group.mediaTrackGroup, index)
    }

    fun choices(tracks: Tracks, kind: Kind): List<Choice> {
        val choices = tracks.groups.filter { it.type == kind.type }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { i ->
                val f = group.getTrackFormat(i)
                val hint = if (kind == Kind.VIDEO) PlayerPreferencePolicy.video(f.height, f.bitrate, f.frameRate)
                    else PlayerPreferencePolicy.language(kind, f.language, f.label, f.roleFlags,
                        f.selectionFlags and C.SELECTION_FLAG_FORCED != 0, f.channelCount)
                Choice(group, i, f, hint)
            }
        }
        return if (kind == Kind.VIDEO) choices.sortedWith(compareByDescending<Choice> { it.format.height }
            .thenByDescending { it.format.bitrate }) else choices
    }

    fun hasSaved(kind: Kind) = desired.containsKey(kind)
    val canSave get() = site != null
    enum class Result { SAVED, CURRENT_ONLY, STALE }

    /** A stale menu cannot write an override for a group that the manifest just replaced. */
    fun choose(p: Player, kind: Kind, choice: Choice? = null, off: Boolean = false): Result {
        require(!off || kind == Kind.TEXT && choice == null)
        val current = choices(p.currentTracks, kind)
        if (choice != null && current.none { it.asOverride() == choice.asOverride() }) return Result.STALE
        val hint = if (off) PlayerPreferencePolicy.subtitlesOff else choice?.hint
        val repeatable = hint != null && (off || PlayerPreferencePolicy.choose(kind, hint, current.map { it.hint }) != null)
        if (repeatable) desired[kind] = requireNotNull(hint) else desired.remove(kind)
        val builder = p.trackSelectionParameters.buildUpon().clearOverridesOfType(kind.type)
            .setTrackTypeDisabled(kind.type, off)
        if (choice != null) builder.setOverrideForType(choice.asOverride())
        p.trackSelectionParameters = builder.build()
        persist()
        return if (site != null && (repeatable || choice == null)) Result.SAVED else Result.CURRENT_ONLY
    }

    fun reset(p: Player) {
        desired.clear()
        persist()
        val builder = p.trackSelectionParameters.buildUpon()
        for (kind in Kind.entries) builder.clearOverridesOfType(kind.type).setTrackTypeDisabled(kind.type, false)
        p.trackSelectionParameters = builder.build()
    }

    /** Do not guess another dub by language alone. If it is missing, keep Media3's
     *  automatic selection, and retain the preference for the next episode. */
    fun restore(p: Player, tracks: Tracks) {
        if (desired.isEmpty()) return
        val before = p.trackSelectionParameters
        val builder = before.buildUpon()
        for ((kind, hint) in desired) {
            val off = kind == Kind.TEXT && hint == PlayerPreferencePolicy.subtitlesOff
            builder.clearOverridesOfType(kind.type).setTrackTypeDisabled(kind.type, off)
            if (off) continue
            val available = choices(tracks, kind)
            // Two video renditions can have the same size, rate and FPS but different
            // codecs. Preserve the exact button chosen while that track is present.
            val existing = available.firstOrNull {
                it.hint == hint && it.asOverride() in before.overrides.values
            }
            val selected = existing ?: PlayerPreferencePolicy.choose(kind, hint, available.map { it.hint })
                ?.let { available[it] } ?: continue
            builder.setOverrideForType(selected.asOverride())
        }
        val next = builder.build()
        if (next != before) p.trackSelectionParameters = next
    }
}
