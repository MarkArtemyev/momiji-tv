package app.momiji.home.display

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Build
import android.provider.Settings

/**
 * Applies a [Preset]: Home's own window always; system-wide display settings only with WRITE_SECURE_SETTINGS,
 * which the owner grants once over ADB. The first value Momiji replaces is remembered, so
 * [Preset.SYSTEM] puts every setting back exactly as it was.
 */
object ScreenTuner {
    const val ADB_GRANT = "adb shell pm grant app.momiji.home android.permission.WRITE_SECURE_SETTINGS"
    const val ADB_REVOKE = "adb shell pm revoke app.momiji.home android.permission.WRITE_SECURE_SETTINGS"
    private const val ORIGINALS = "momiji_screen_originals"

    /**
     * Wide colour lets P3 photos and wallpapers use the panel's gamut; HDR mode (Android 14+) lets an Ultra HDR
     * wallpaper shine above SDR white, so it is only asked for when the wallpaper actually carries a gain map.
     * The refresh rate only ever goes up to a rate the panel reaches without blanking.
     */
    fun applyWindow(activity: Activity, preset: Preset, facts: ScreenFacts, hdrWallpaper: Boolean) {
        val tuning = ScreenPlan.tuning(preset)
        val window = activity.window
        val colorMode = when {
            Build.VERSION.SDK_INT >= 34 && tuning.hdrWallpaper && hdrWallpaper && facts.hdrScreen -> ActivityInfo.COLOR_MODE_HDR
            tuning.wideColor && facts.wideColor -> ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
            else -> ActivityInfo.COLOR_MODE_DEFAULT
        }
        if (window.colorMode != colorMode) window.colorMode = colorMode
        val attributes = window.attributes
        val target = ScreenPlan.preferredModeId(preset, facts, attributes.preferredDisplayModeId)
        if (attributes.preferredDisplayModeId != target) {
            attributes.preferredDisplayModeId = target
            window.attributes = attributes
        }
    }

    class Outcome(val applied: List<String>, val failed: List<String>)

    fun needsRestore(context: Context): Boolean = originals(context).all.isNotEmpty()

    @Synchronized
    fun applySystem(context: Context, preset: Preset, facts: ScreenFacts): Outcome {
        val originals = originals(context)
        val applied = ArrayList<String>()
        val failed = ArrayList<String>()
        if (preset == Preset.SYSTEM) {
            val entries = originals.all
            if (!DisplayProbe.canWriteSettings(context)) {
                return Outcome(emptyList(), entries.keys.map { it.substringAfter(':') })
            }
            val editor = originals.edit()
            for ((name, value) in entries) {
                val table = if (name.startsWith("GLOBAL:")) Table.GLOBAL else Table.SECURE
                val key = name.substringAfter(':')
                val original = ScreenPlan.restorableValue(value as? Int, null)
                if (original == null) {
                    editor.remove(name)
                    failed.add(key)
                } else if (write(context, table, key, original)) {
                    editor.remove(name)
                    applied.add(key)
                } else {
                    failed.add(key)
                }
            }
            editor.apply()
            return Outcome(applied, failed)
        }

        val current = DisplayProbe.settings(context)
        val changes = ScreenPlan.changes(preset, facts.copy(settings = current))
        if (!DisplayProbe.canWriteSettings(context)) return Outcome(emptyList(), changes.map { it.label })
        for (change in changes) {
            val name = "${change.table}:${change.key}"
            val value = ScreenPlan.restorableValue(originals.all[name] as? Int, ScreenPlan.current(current, change.key))
            if (value == null) {
                failed.add(change.label)
                continue
            }
            if (!originals.contains(name)) {
                // Persist the original before touching the system setting.
                if (!originals.edit().putInt(name, value).commit()) {
                    originals.edit().remove(name).apply()
                    failed.add(change.label)
                    continue
                }
            }
            if (write(context, change.table, change.key, change.value)) applied.add(change.label) else failed.add(change.label)
        }
        return Outcome(applied, failed)
    }

    private fun originals(context: Context) =
        context.getSharedPreferences(ORIGINALS, Context.MODE_PRIVATE)

    private fun write(context: Context, table: Table, key: String, value: Int): Boolean = runCatching {
        val resolver = context.contentResolver
        if (table == Table.GLOBAL) Settings.Global.putInt(resolver, key, value) else Settings.Secure.putInt(resolver, key, value)
    }.getOrDefault(false)
}
