package app.momiji.home.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.momiji.home.media.WatchRecord
import kotlin.math.max

/** The theme remains visible to the left. Pictures are shared with visible poster cards. */
class CinemaBackdrop(context: Context) : FrameLayout(context) {
    private val art = object : View(context) {
        var picture: Bitmap? = null
        private val brush = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val bounds = RectF()
        private val shade = Paint()
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            shade.shader = LinearGradient(w*.41f, 0f, w*.87f, 0f,
                intArrayOf(0xff071327.toInt(),0xe009162c.toInt(),0x3708172e),
                floatArrayOf(0f,.46f,1f), Shader.TileMode.CLAMP)
        }
        override fun onDraw(canvas: Canvas) {
            val image = picture ?: return
            val scale = max(width * .65f / image.width, height.toFloat() / image.height)
            val x = (width * .77f - image.width * scale * .5f).coerceAtMost(width - image.width * scale)
            val y = (height - image.height * scale) * .5f
            bounds.set(x, y, x + image.width * scale, y + image.height * scale)
            canvas.drawColor(0xff071327.toInt())
            canvas.drawBitmap(image,null,bounds,brush)
            canvas.drawRect(0f,0f,width.toFloat(),height.toFloat(),shade)
        }
    }
    private val caption = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((resources.displayMetrics.widthPixels * .71f).toInt() + dp(16),dp(48),dp(38),dp(40))
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x00051121,0xdd051121.toInt(),0xff051121.toInt()))
    }
    private fun label(size: Float, lines: Int, color: Int) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        setShadowLayer(5f,0f,2f,0xee071327.toInt())
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        caption.addView(this,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(6) })
    }
    private val title = label(22f, 3, HomePalette.SNOW).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val info = label(13f, 2, 0xffffcc80.toInt())
    private val description = label(13f, 5, HomePalette.FROST)
    private var current: WatchRecord? = null
    private var animateArt = false
    private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(art, LayoutParams(-1,-1))
        addView(caption,LayoutParams(-1,-2,Gravity.BOTTOM))
        clear()
    }

    fun select(record: WatchRecord, animate: Boolean) {
        if (record == current) return
        clear()
        if (!record.hasPoster && record.info.line.isBlank() && record.info.description.isBlank()) return
        animateArt = animate
        current = record
        visibility = VISIBLE
        title.text = record.title
        val facts = listOf(record.info.year, record.info.genre).filter(String::isNotBlank).joinToString("  ·  ")
        info.text = listOf(record.info.episodeLabel, facts).filter(String::isNotBlank).joinToString("\n")
        description.text = record.info.description
        info.visibility = if (info.text.isEmpty()) GONE else VISIBLE
        description.visibility = if (description.text.isEmpty()) GONE else VISIBLE
    }
    fun show(record: WatchRecord, bitmap: Bitmap?) {
        if (current != record || bitmap == null || art.picture === bitmap) return
        art.picture = bitmap
        art.invalidate()
        if (animateArt) art.animate().alpha(1f).setDuration(310).start() else art.alpha = 1f
    }
    fun clear() {
        current = null
        art.animate().cancel()
        art.alpha = 0f
        art.picture = null
        visibility = GONE
        title.text = ""; info.text = ""; description.text = ""
    }
}
