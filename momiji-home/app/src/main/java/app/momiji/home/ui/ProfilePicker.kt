package app.momiji.home.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.momiji.home.R
import app.momiji.home.data.HomeStore
import kotlin.math.roundToInt

/** Profiles, their artwork and the current selection are all local to the TV. */
class ProfilePicker(private val activity: Activity, private val store: HomeStore) {
    private val density = activity.resources.displayMetrics.density
    private fun dp(n: Int) = (n * density).roundToInt()
    private val panelWidth get() = minOf(dp(660), activity.resources.displayMetrics.widthPixels - dp(48))
    private fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER }
    private fun text(label: String, size: Int) = TextView(activity).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size.toFloat())
        setTextColor(HomePalette.SNOW)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
    }

    private fun surface(fill: Int, edge: Int = Color.TRANSPARENT, thickness: Int = 1) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(14).toFloat()
            setStroke(dp(thickness), edge)
        }

    private fun focusBackground(active: Boolean = false, accent: Int = HomePalette.AMBER) =
        StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), surface(0xff42678c.toInt(), HomePalette.SNOW, 3))
            addState(intArrayOf(android.R.attr.state_hovered), surface(0xff32577c.toInt(), HomePalette.SNOW, 2))
            addState(intArrayOf(android.R.attr.state_focused), surface(0xff32577c.toInt(), HomePalette.SNOW, 3))
            addState(intArrayOf(), surface(0x50142e4e, if (active) accent else 0x503e6082, if (active) 2 else 1))
        }

    private fun panel(title: String, content: LinearLayout, initial: View, dialog: Dialog) {
        val box = row().apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(19), dp(20), dp(20))
            addView(text(title, 24).apply {
                if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            })
            addView(content, LinearLayout.LayoutParams(-1, WRAP_CONTENT).apply { topMargin = dp(15) })
        }
        val scroll = ScrollView(activity).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xff203c5a.toInt(), 0xff0a172b.toInt())).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), 0x527397b9)
            }
            addView(box)
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.64f)
        }
        dialog.show()
        dialog.window?.setLayout(panelWidth, WRAP_CONTENT)
        initial.requestFocus()
    }

    private fun card(name: String, icon: Drawable?, selected: Boolean, accent: Int, action: () -> Unit) =
        row().apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            isSelected = selected
            setDefaultFocusHighlightEnabled(false)
            contentDescription = name
            background = focusBackground(selected, accent)
            setPadding(dp(7), dp(12), dp(7), dp(10))
            addView(ImageView(activity).apply {
                setImageDrawable(icon)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, dp(72), dp(72))
            addView(text(name, 14).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-1, WRAP_CONTENT).apply { topMargin = dp(7) })
            addView(View(activity).apply {
                background = surface(if (selected) accent else Color.TRANSPARENT, thickness = 0)
            }, LinearLayout.LayoutParams(dp(20), dp(3)).apply { topMargin = dp(5) })
            setOnClickListener { action() }
        }

    fun show(onSelect: (String) -> Unit, onCreate: () -> Unit, onManage: () -> Unit, onAvatar: () -> Unit) {
        val profiles = store.profiles()
        val active = store.activeProfile()
        val dialog = Dialog(activity)
        val body = row().apply { orientation = LinearLayout.VERTICAL }
        val strip = row()
        val preferences = prefs(activity)
        // Removed profiles must not accumulate identifiers in the local avatar preferences.
        val valid = profiles.map { it.id }.toSet()
        val stale = preferences.all.keys - valid
        if (stale.isNotEmpty()) preferences.edit().apply { stale.forEach { remove(it) } }.apply()
        var initial: LinearLayout? = null
        val width = minOf(dp(169), (panelWidth - dp(40)) / profiles.size.coerceIn(1, 4))
        for (profile in profiles) {
            val selected = profile.id == active.id
            val tile = card(profile.name, avatar(activity, profile.id), selected, profile.accent) {
                dialog.dismiss()
                if (store.profiles().any { it.id == profile.id }) onSelect(profile.id)
            }
            if (selected) initial = tile
            strip.addView(tile, LinearLayout.LayoutParams(width - dp(10), dp(149)).apply {
                setMargins(dp(5), 0, dp(5), 0)
            })
        }
        val viewport = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        }
        body.addView(viewport, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        val actions = row()
        fun command(label: String, click: () -> Unit) {
            actions.addView(text(label, 14).apply {
                isFocusable = true
                setDefaultFocusHighlightEnabled(false)
                background = focusBackground()
                setOnClickListener { click() }
            }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        command("Новый профиль") { dialog.dismiss(); onCreate() }
        command("Сменить аватар") {
            chooseAvatar(active.id, active.name, active.accent) {
                (initial?.getChildAt(0) as? ImageView)?.setImageDrawable(avatar(activity, active.id))
                onAvatar()
            }
        }
        command("Настройки профиля") { dialog.dismiss(); onManage() }
        body.addView(actions, LinearLayout.LayoutParams(-1, WRAP_CONTENT).apply { topMargin = dp(18) })
        panel("Кто смотрит?", body, initial ?: strip.getChildAt(0), dialog)
    }

    private fun chooseAvatar(id: String, name: String, accent: Int, changed: () -> Unit) {
        val dialog = Dialog(activity)
        val current = choice(activity, id)
        val grid = row().apply { orientation = LinearLayout.VERTICAL }
        var initial: View? = null
        for (line in choices.chunked(3)) {
            val strip = row()
            for (item in line) {
                val tile = card(item.label, activity.getDrawable(item.icon), item == current, accent) {
                    if (store.profiles().any { it.id == id }) {
                        prefs(activity).edit().putString(id, item.key).apply()
                        changed()
                    }
                    dialog.dismiss()
                }
                if (item == current) initial = tile
                strip.addView(tile, LinearLayout.LayoutParams(0, dp(130), 1f).apply {
                    setMargins(dp(5), dp(5), dp(5), dp(5))
                })
            }
            grid.addView(strip, LinearLayout.LayoutParams(-1, WRAP_CONTENT))
        }
        panel("Аватар · $name", grid, checkNotNull(initial), dialog)
    }

    companion object {
        private data class Choice(val key: String, val label: String, val icon: Int)
        private val choices = listOf(
            Choice("fox", "Лис", R.drawable.avatar_fox),
            Choice("rabbit", "Заяц", R.drawable.avatar_rabbit),
            Choice("cat", "Кот", R.drawable.avatar_cat),
            Choice("owl", "Сова", R.drawable.avatar_owl),
            Choice("panda", "Панда", R.drawable.avatar_panda),
            Choice("tanuki", "Тануки", R.drawable.avatar_tanuki)
        )
        private fun prefs(context: Context) = context.getSharedPreferences("momiji_avatars", Context.MODE_PRIVATE)
        private fun choice(context: Context, id: String): Choice {
            val selected = prefs(context).getString(id, null)
            return choices.firstOrNull { it.key == selected }
                ?: choices[if (id == "main") 0 else Math.floorMod(id.hashCode(), choices.size)]
        }
        fun avatar(context: Context, id: String): Drawable? = context.getDrawable(choice(context, id).icon)
        fun forget(context: Context, id: String) { prefs(context).edit().remove(id).apply() }
    }
}
