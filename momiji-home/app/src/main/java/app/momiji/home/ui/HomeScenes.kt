package app.momiji.home.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.view.View
import app.momiji.home.R
import app.momiji.home.data.HomeStore
import app.momiji.home.model.HomeLayout
import app.momiji.home.model.HomeWallpaper
import java.util.Calendar

/** Scene selection and light belong to the physical display. Particle settings stay per profile. */
class HomeScenes(private val activity: Activity, private val store: HomeStore = HomeStore(activity)) {
    private enum class Mode(val label: String) {
        WALLPAPER("Выбранный фон"), CALENDAR("По календарю"), WINTER("Зимний вечер"),
        SPRING("Цветение сакуры"), SUMMER("Летний залив"), AUTUMN("Осенние горы")
    }
    private val prefs = activity.getSharedPreferences("momiji_scenes", Context.MODE_PRIVATE)
    private val mode: Mode get() {
        val saved = prefs.getString("mode", null)
        return Mode.entries.firstOrNull { it.name == saved } ?: Mode.WALLPAPER
    }
    private val lighting get() = prefs.getBoolean("light", true)
    private val village get() = prefs.getBoolean("village", true)
    private var backdrop: HomeBackdrop? = null
    private var timeSlot = -1
    private var current = Mode.WALLPAPER

    fun useWallpaper() { prefs.edit().remove("mode").apply() }

    private fun resolve(choice: HomeWallpaper, now: Calendar): Mode = when (val selected = mode) {
        Mode.WALLPAPER -> when (choice) {
            HomeWallpaper.WINTER -> Mode.WINTER
            HomeWallpaper.AUTUMN -> Mode.AUTUMN
            HomeWallpaper.CUSTOM -> Mode.WALLPAPER
        }
        Mode.CALENDAR -> when (now.get(Calendar.MONTH)) {
            in Calendar.MARCH..Calendar.MAY -> Mode.SPRING
            in Calendar.JUNE..Calendar.AUGUST -> Mode.SUMMER
            in Calendar.SEPTEMBER..Calendar.NOVEMBER -> Mode.AUTUMN
            else -> Mode.WINTER
        }
        else -> selected
    }

    fun title(choice: HomeWallpaper): String = when (mode) {
        Mode.WALLPAPER -> choice.title
        Mode.CALENDAR -> "По календарю · ${resolve(choice, Calendar.getInstance()).label}"
        else -> mode.label
    }

    private fun slot(now: Calendar): Int =
        (now.get(Calendar.MONTH) * 24 + now.get(Calendar.HOUR_OF_DAY)) * 6 + now.get(Calendar.MINUTE) / 10

    fun timeChanged(): Boolean = timeSlot != slot(Calendar.getInstance())

    fun apply(backdrop: HomeBackdrop, choice: HomeWallpaper, uri: String?): Boolean {
        val now = Calendar.getInstance()
        this.backdrop = backdrop
        timeSlot = slot(now)
        current = resolve(choice, now)
        val winterPalette = current == Mode.WINTER || current == Mode.SPRING || current == Mode.SUMMER
        when (current) {
            Mode.WINTER -> backdrop.setWallpaper(HomeWallpaper.WINTER, null)
            Mode.SPRING -> backdrop.setWallpaper(HomeWallpaper.WINTER, null, R.drawable.momiji_spring)
            Mode.SUMMER -> backdrop.setWallpaper(HomeWallpaper.WINTER, null, R.drawable.momiji_summer)
            Mode.AUTUMN -> backdrop.setWallpaper(HomeWallpaper.AUTUMN, null)
            else -> backdrop.setWallpaper(choice, uri)
        }
        // Preserve the imported photo, including its gain map and chosen HDR presentation.
        backdrop.setLighting(if (lighting && current != Mode.WALLPAPER) daylight(now) else null)
        return winterPalette
    }

    /** Smooth daylight and warm twilight, sampled by the activity's existing minute tick. */
    private fun daylight(now: Calendar): ColorMatrixColorFilter {
        val hour = now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60f
        val day = minOf((hour - 5f) / 4f, (20f - hour) / 4f).coerceIn(0f, 1f)
        val dusk = maxOf(1f - kotlin.math.abs(hour - 7f) / 2f, 1f - kotlin.math.abs(hour - 18f) / 2f).coerceAtLeast(0f)
        val brightness = .88f + .19f * day
        return ColorMatrixColorFilter(floatArrayOf(
            brightness + .09f * dusk, 0f, 0f, 0f, 8f * day + 8f * dusk,
            0f, brightness, 0f, 0f, 10f * day,
            0f, 0f, .97f + .06f * day - .13f * dusk, 0f, 5f + 9f * day,
            0f, 0f, 0f, 1f, 0f
        ))
    }

    fun sync(ambient: AmbientView, layout: HomeLayout, accent: Int, permitted: Boolean, home: Boolean, running: Boolean) {
        val effect = if (permitted) AmbientEffect.entries.firstOrNull { it.name == layout.ambientEffect } ?: AmbientEffect.OFF
            else AmbientEffect.OFF
        val colors = intArrayOf(if (effect == AmbientEffect.SNOW) HomePalette.SNOW else accent,
            Color.rgb(255,181,91), Color.rgb(114,225,171), Color.rgb(193,162,255), Color.rgb(153,215,255))
        val visible = home && effect != AmbientEffect.OFF
        ambient.villageScene = backdrop.takeIf { current == Mode.WINTER && effect == AmbientEffect.SNOW && village }
        ambient.configure(effect, layout.ambientIntensity, floatArrayOf(.6f,1f,1.4f)[layout.ambientSpeed], colors[layout.ambientColor])
        ambient.visibility = if (visible) View.VISIBLE else View.GONE
        ambient.setRunning(visible && running)
    }

    fun showSettings(choice: HomeWallpaper, changed: () -> Unit) = showSettings(choice, changed, 0)

    private fun showSettings(choice: HomeWallpaper, changed: () -> Unit, focus: Int) {
        val active = store.activeProfile()
        val layout = store.layout(active.id)
        val names = arrayOf("Выключен", "Листопад", "Светлячки", "Звёзды", "Снег")
        val effects = AmbientEffect.entries
        val chosen = effects.indexOfFirst { it.name == layout.ambientEffect }.coerceAtLeast(0)
        val sources = Mode.entries.filter { it != Mode.WALLPAPER || choice == HomeWallpaper.CUSTOM }
        val selected = if (mode == Mode.WALLPAPER) resolve(choice, Calendar.getInstance()) else mode
        val labels = arrayOf(
            "Сцена · ${title(choice)}",
            "Освещение · " + if (lighting) "по времени суток" else "исходное",
            "Эффект профиля · ${names[chosen]}",
            "Дым и огни зимой · " + if (village) "включены" else "выключены",
            "Как работают сцены"
        )
        fun update(index: Int) {
            changed()
            if (!activity.isFinishing && !activity.isDestroyed) showSettings(choice, changed, index)
        }
        val settings = AlertDialog.Builder(activity).setTitle("Сцены и освещение").setItems(labels) { _, index ->
            when (index) {
                0 -> AlertDialog.Builder(activity).setTitle("Сцена для телевизора")
                    .setSingleChoiceItems(sources.map { if (it == Mode.WALLPAPER) choice.title else it.label }.toTypedArray(),
                        sources.indexOf(selected)) { dialog, which ->
                        prefs.edit().putString("mode", sources[which].name).apply()
                        dialog.dismiss()
                        update(index)
                    }.setNegativeButton("Отмена", null).show()
                1 -> { prefs.edit().putBoolean("light", !lighting).apply(); update(index) }
                2 -> AlertDialog.Builder(activity).setTitle("Эффект · ${active.name}")
                    .setSingleChoiceItems(names, chosen) { dialog, which ->
                        if (store.profiles().any { it.id == active.id })
                            store.setLayout(active.id, store.layout(active.id).copy(ambientEffect = effects[which].name))
                        dialog.dismiss()
                        update(index)
                    }.setNegativeButton("Отмена", null).show()
                3 -> { prefs.edit().putBoolean("village", !village).apply(); update(index) }
                4 -> AlertDialog.Builder(activity).setTitle("Сцены на главном экране")
                    .setMessage("По календарю фон меняется в марте, июне, сентябре и декабре. Утром и вечером свет теплее, ночью приглушён. Свои фотографии сохраняют исходные цвета.\n\nДля живой деревни выбери «Зимний вечер» и эффект «Снег». Скорость, цвет и плотность можно менять в «Атмосферных эффектах». В экономном режиме и при отключении анимации фон остаётся неподвижным.")
                    .setPositiveButton("Понятно", null).show()
            }
        }.setNegativeButton("Готово", null).show()
        settings.listView.setSelection(focus)
    }
}
