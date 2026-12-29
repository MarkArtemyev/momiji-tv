package app.momiji.home.ui

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.net.Uri
import android.text.StaticLayout
import android.text.TextUtils
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import app.momiji.home.R
import app.momiji.home.model.HomeWallpaper
import app.momiji.home.model.PerformanceMode
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min

object HomePalette {
    const val BACKGROUND: Int = 0xff101216.toInt()
    const val SURFACE: Int = 0xff22262d.toInt()
    const val TEXT: Int = 0xfff6f1e7.toInt()
    const val MUTED: Int = 0xffbdc1c7.toInt()
    const val AMBER: Int = 0xffebbe77.toInt()
    const val BORDER: Int = 0xff41464f.toInt()
    const val NIGHT: Int = 0xff071327.toInt()
    const val WINTER_PANEL: Int = 0xff172b45.toInt()
    const val SNOW: Int = 0xfff5faff.toInt()
    const val FROST: Int = 0xffc6dbf1.toInt()
}

/** One static, sampled backdrop. Only decoding runs off the UI thread. */
class HomeBackdrop(context: Context) : View(context) {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "Momiji-Wallpaper").apply { isDaemon = true } }
    private val generation = AtomicInteger()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadePaint = Paint()
    private val edgePaint = Paint()
    private val source = Rect()
    private val destination = RectF()
    private var picture: Bitmap? = null
    private var shade: LinearGradient? = null
    private var mode = PerformanceMode.BALANCED
    private var closed = false
    private var scene: HomeWallpaper? = null
    private var pictureResource = 0
    private var lightFilter: ColorFilter? = null
    internal var winterReady = false
        private set
    private var requestedWallpaper: String? = null
    private var loadingWallpaper = false
    /** True when the wallpaper is an Ultra HDR photo (it carries a gain map), so the window may switch to HDR. */
    var hdrWallpaper = false; private set
    var onHdrChanged: ((Boolean) -> Unit)? = null
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; setWillNotDraw(false) }

    internal fun setLighting(filter: ColorFilter?) {
        if (lightFilter === filter) return
        lightFilter = filter
        paint.colorFilter = filter
        invalidate()
    }

    fun setWallpaper(choice: HomeWallpaper, customUri: String?, resource: Int = if (choice == HomeWallpaper.WINTER) R.drawable.momiji_winter else R.raw.home_wallpaper) {
        if (closed) return
        val uri = customUri.takeIf { choice == HomeWallpaper.CUSTOM }
        if (scene == choice && pictureResource == resource && requestedWallpaper == uri && (loadingWallpaper || picture != null)) return
        scene = choice
        pictureResource = resource
        winterReady = false
        requestedWallpaper = uri
        updateShade()
        loadingWallpaper = true
        val request = generation.incrementAndGet()
        worker.execute {
            val fallback = resource
            val bitmap = uri?.let { runCatching { decode(it, fallback) }.getOrNull() }
                ?: runCatching { decode(null, fallback) }.getOrNull()
            post {
                if (closed || generation.get() != request) { bitmap?.recycle(); return@post }
                loadingWallpaper = false
                // Do not recycle the old bitmap: a hardware display list may still use it.
                picture = bitmap
                winterReady = bitmap != null && choice == HomeWallpaper.WINTER && resource == R.drawable.momiji_winter
                val hdr = android.os.Build.VERSION.SDK_INT >= 34 && bitmap?.hasGainmap() == true
                if (hdr != hdrWallpaper) { hdrWallpaper = hdr; onHdrChanged?.invoke(hdr) }
                crop()
                invalidate()
            }
        }
    }

    private fun decode(uri: String?, fallback: Int): Bitmap? {
        fun open(): java.io.InputStream? = if (uri != null) {
            val parsed = Uri.parse(uri)
            when (parsed.scheme) {
                "content", "android.resource" -> context.contentResolver.openInputStream(parsed)
                "file" -> runCatching {
                    // Only copies imported into this app's own wallpaper folder may be decoded.
                    if (!parsed.authority.isNullOrEmpty()) return@runCatching null
                    val path = parsed.path ?: return@runCatching null
                    val root = File(context.filesDir, "wallpapers").canonicalFile
                    val file = File(path).canonicalFile
                    if (!file.path.startsWith(root.path + File.separator) || !file.isFile ||
                        file.length() !in 1L..(20L * 1024 * 1024)) null
                    else file.inputStream()
                }.getOrNull()
                else -> null
            }
        } else {
            resources.openRawResource(fallback)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 1920 || bounds.outHeight / sample > 1440) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        return open()?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    fun setMode(mode: PerformanceMode) { if (this.mode != mode) { this.mode = mode; updateShade(); invalidate() } }
    private fun updateShade() {
        if (height == 0 || width == 0) return
        if (scene == HomeWallpaper.WINTER) {
            // Protect the header and the labels along the left edge. Keep the moon,
            // the lanterns and the fox clear in the middle and right of the frame.
            val left = when (mode) {
                PerformanceMode.LITE -> 0xb0071327.toInt()
                PerformanceMode.BALANCED -> 0x8a071327.toInt()
                PerformanceMode.CINEMA -> 0x60071327
            }
            edgePaint.shader = LinearGradient(0f, 0f, width * .70f, 0f,
                intArrayOf(left, 0x54071327, 0x00071327), floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP)
            shadePaint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
                intArrayOf(0xad071327.toInt(), 0x0b071327, 0x0b071327, 0x9b071327.toInt()),
                floatArrayOf(0f, .19f, .59f, 1f), Shader.TileMode.CLAMP)
            return
        }
        val middle = when (mode) {
            PerformanceMode.LITE -> 0xaa101216.toInt()
            PerformanceMode.BALANCED -> 0x76101216
            PerformanceMode.CINEMA -> 0x46101216
        }
        val top = if (mode == PerformanceMode.CINEMA) 0x9b101216.toInt() else 0xc6101216.toInt()
        shade = LinearGradient(0f, 0f, 0f, height.toFloat(),
            intArrayOf(top, middle, 0xe8101216.toInt(), HomePalette.BACKGROUND),
            floatArrayOf(0f, .34f, .76f, 1f), Shader.TileMode.CLAMP)
        shadePaint.shader = shade
    }
    private fun crop() {
        val bitmap = picture ?: return
        if (width == 0 || height == 0) return
        val scale = max(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val visibleWidth = min(bitmap.width, (width / scale).toInt().coerceAtLeast(1))
        val visibleHeight = min(bitmap.height, (height / scale).toInt().coerceAtLeast(1))
        val left = (bitmap.width - visibleWidth) / 2
        val top = (bitmap.height - visibleHeight) / 2
        source.set(left, top, left + visibleWidth, top + visibleHeight)
        destination.set(0f, 0f, width.toFloat(), height.toFloat())
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w,h,oldw,oldh); crop(); updateShade() }
    override fun onDraw(canvas: Canvas) {
        val winter = scene == HomeWallpaper.WINTER
        canvas.drawColor(if (winter) HomePalette.NIGHT else HomePalette.BACKGROUND)
        picture?.takeUnless { it.isRecycled }?.let { canvas.drawBitmap(it, source, destination, paint) }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shadePaint)
        if (winter) canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), edgePaint)
    }
    fun close() { if (closed) return; closed = true; loadingWallpaper = false; generation.incrementAndGet(); worker.shutdownNow(); picture = null; invalidate() }
}

/** A single custom-drawn TV card. Pointer hover and remote focus are mutually exclusive. */
class HomeTileView(context: Context, private val winter: Boolean = false) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density
    private val cardPath = Path()
    private val borderPath = Path()
    private val bounds = RectF()
    private val imageSource = Rect()
    private val playPath = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = HomePalette.SURFACE }
    private val focusFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = HomePalette.SNOW }
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val overlay = Paint()
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2.4f) }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1.6f); strokeCap = Paint.Cap.ROUND; color = HomePalette.MUTED }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textSize = dp(15f); color = HomePalette.TEXT }
    private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.NORMAL); textSize = dp(10.5f); color = HomePalette.MUTED }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textSize = dp(8.5f); color = HomePalette.TEXT }
    private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xc9101216.toInt() }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val progressTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x3dffffff }
    private val badgeRect = RectF()
    private val iconRect = RectF()
    private var artwork: Bitmap? = null
    private var avatar: Drawable? = null
    private var pointerMode = false
    private var hover = false
    private var highlighted = false
    private var displayTitle = ""
    private var displaySubtitle = ""
    private var badgeWidth = 0f
    private var watchCard: WatchCard? = null
    var title: String = ""
        set(value) { field = value; updateText(); updateDescription(); invalidate() }
    var subtitle: String = ""
        set(value) { field = value; updateText(); updateDescription(); invalidate() }
    var accent: Int = HomePalette.AMBER
        set(value) { field = value; progressPaint.color = value; invalidate() }
    var kind: String = "app"
        set(value) { field = value; updateText(); updateDescription(); invalidate() }
    var performanceMode: PerformanceMode = PerformanceMode.BALANCED
        set(value) { field = value; updateHighlight() }
    var roundCards: Boolean = true
        set(value) { field = value; if (width > 0) updateShape(); invalidate() }
    var largeText: Boolean = false
        set(value) { field = value; updateText(); invalidate() }
    var showAppLabel: Boolean = true
        set(value) { field=value; invalidate() }
    var fontFamily: String = "sans-serif-medium"
        set(value) { field = value; updateText(); invalidate() }
    var progress: Float = 0f
        set(value) { field = value.takeIf { it.isFinite() }?.coerceIn(0f,1f) ?: 0f; invalidate() }
    var completed: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (kind == "watch") { updateText(); updateDescription(); invalidate() }
        }
    var badge: String = ""
        set(value) {
            field = value
            badgeWidth = badgePaint.measureText(value) + dp(14f)
            if (kind == "watch") { updateText(); updateDescription() }
            invalidate()
        }

    init {
        if (winter) {
            titlePaint.color = HomePalette.SNOW
            subPaint.color = HomePalette.FROST
            badgeFill.color = 0xc9071327.toInt()
        }
        setDefaultFocusHighlightEnabled(false)
        isFocusable = true
        isFocusableInTouchMode = false
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        progressPaint.color = accent
        setWillNotDraw(false)
    }

    fun setArtwork(bitmap: Bitmap?) {
        if (artwork === bitmap) return
        artwork = bitmap
        if (kind == "watch") {
            if (width > 0 && height > 0) watchCard?.update()
        } else updateCrop()
        invalidate()
    }

    fun setAvatar(icon: Drawable?) {
        avatar = icon
        updateText()
        invalidate()
    }
    fun setPointerMode(pointer: Boolean) {
        if (pointerMode == pointer) return
        pointerMode = pointer
        hover = false
        updateHighlight()
    }
    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus,direction,previouslyFocusedRect)
        updateHighlight()
    }
    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (!pointerMode) return super.onHoverEvent(event)
        val nowHover = event.actionMasked != MotionEvent.ACTION_HOVER_EXIT
        if (hover != nowHover) { hover = nowHover; updateHighlight() }
        return super.onHoverEvent(event)
    }
    private fun updateHighlight() {
        highlighted = if (pointerMode) hover else isFocused
        animate().cancel()
        val motion = performanceMode != PerformanceMode.LITE && !pointerMode && android.animation.ValueAnimator.areAnimatorsEnabled()
        val target = if (highlighted && motion) when (performanceMode) {
            PerformanceMode.LITE -> 1f
            PerformanceMode.BALANCED -> 1.045f
            PerformanceMode.CINEMA -> 1.065f
        } else 1f
        if (!motion || !isAttachedToWindow) {
            scaleX = target; scaleY = target
        } else {
            val anim = animate().scaleX(target).scaleY(target).setDuration(if (performanceMode == PerformanceMode.CINEMA) 160 else 130)
            if (kind == "watch") anim.setUpdateListener { if (artwork != null) invalidate() }
            anim.start()
        }
        translationZ = if (highlighted) dp(2f) else 0f
        invalidate()
    }
    var episodeLabel = ""
    private val watchSubtitle: String
        get() = subtitle.ifBlank { if (completed) "Просмотрено" else "Продолжить" }

    override fun getAccessibilityClassName(): CharSequence =
        if (kind == "watch") android.widget.Button::class.java.name else super.getAccessibilityClassName()

    private fun updateDescription() {
        contentDescription = when {
            kind == "watch" -> listOf(title, badge, watchSubtitle).filter { it.isNotBlank() }.joinToString(", ")
            subtitle.isBlank() -> title
            else -> "$title, $subtitle"
        }
    }
    private fun updateText() {
        titlePaint.typeface = Typeface.create(fontFamily,Typeface.NORMAL)
        subPaint.typeface = Typeface.create(if (fontFamily == "sans-serif-medium") "sans-serif" else fontFamily,Typeface.NORMAL)
        if (kind == "watch") {
            if (width > 0 && height > 0) {
                val card = watchCard ?: WatchCard().also { watchCard = it }
                card.update()
            }
            return
        }
        titlePaint.textSize = dp((if (kind == "action" && height <= dp(44f)) 12f else 15f) * if (largeText) 1.12f else 1f)
        subPaint.textSize = dp(if (largeText) 11.5f else 10.5f)
        avatar?.setBounds(dp(7f).toInt(), (height / 2 - dp(12f)).toInt(), dp(31f).toInt(), (height / 2 + dp(12f)).toInt())
        val padding = if (avatar != null) 44f else if (kind == "action" && height <= dp(44f)) 16f else 28f
        val available = (width - dp(padding)).coerceAtLeast(0f)
        displayTitle = TextUtils.ellipsize(title,titlePaint,available,TextUtils.TruncateAt.END).toString()
        displaySubtitle = TextUtils.ellipsize(subtitle,subPaint,available,TextUtils.TruncateAt.END).toString()
    }
    private fun updateCrop() {
        val bitmap = artwork ?: return
        if (bitmap.isRecycled || width == 0 || height == 0) return
        val factor = max(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val sw = min(bitmap.width,(width / factor).toInt().coerceAtLeast(1))
        val sh = min(bitmap.height,(height / factor).toInt().coerceAtLeast(1))
        val x = (bitmap.width - sw) / 2
        val y = (bitmap.height - sh) / 2
        imageSource.set(x,y,x+sw,y+sh)
    }
    override fun onSizeChanged(w: Int,h: Int,oldw: Int,oldh: Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        bounds.set(0f,0f,w.toFloat(),h.toFloat())
        playPath.reset()
        playPath.moveTo(w*.5f-dp(8f),h*.38f-dp(12f))
        playPath.lineTo(w*.5f+dp(13f),h*.38f)
        playPath.lineTo(w*.5f-dp(8f),h*.38f+dp(12f)); playPath.close()
        updateShape()
        if (winter) {
            fill.shader = LinearGradient(0f,0f,w*.35f,h.toFloat(),
                intArrayOf(0xed244160.toInt(),0xee172b45.toInt(),0xf0102036.toInt()),
                floatArrayOf(0f,.46f,1f),Shader.TileMode.CLAMP)
            overlay.shader = LinearGradient(0f,h*.16f,0f,h.toFloat(),
                intArrayOf(0x00071327,0x54071327,0xfa071327.toInt()),floatArrayOf(0f,.38f,1f),Shader.TileMode.CLAMP)
        } else {
            overlay.shader = LinearGradient(0f,h*.22f,0f,h.toFloat(),
                intArrayOf(0x00101216,0x2c101216,0xed101216.toInt()),floatArrayOf(0f,.35f,1f),Shader.TileMode.CLAMP)
        }
        updateCrop(); updateText()
    }
    private fun updateShape() {
        val radius = if (!roundCards) 4f else if (winter && height <= dp(44f)) 18f else 14f
        cardPath.reset(); cardPath.addRoundRect(bounds,dp(radius),dp(radius),Path.Direction.CW)
        val inset = dp(if (winter) 1.6f else 1.3f)
        borderPath.reset(); borderPath.addRoundRect(inset,inset,width-inset,height-inset,dp(radius-1f),dp(radius-1f),Path.Direction.CW)
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val save = canvas.save()
        canvas.clipPath(cardPath)
        if (kind == "watch") watchCard?.draw(canvas) else drawTile(canvas)
        canvas.restoreToCount(save)
        stroke.color = when {
            highlighted && winter -> HomePalette.SNOW
            highlighted -> accent
            isSelected -> accent
            winter -> 0x51c1ddff
            else -> 0x50494f59
        }
        stroke.strokeWidth = dp(if (highlighted && winter) 3f else if (highlighted) 2.4f else .8f)
        canvas.drawPath(borderPath,stroke)
    }
    private fun drawTile(canvas: Canvas) {
        val action = kind == "action" || kind == "input"
        val light = winter && action && highlighted
        canvas.drawRect(bounds,if (light) focusFill else fill)
        if (!action) {
            val bitmap = artwork
            if (bitmap != null && !bitmap.isRecycled) canvas.drawBitmap(bitmap,imageSource,bounds,imagePaint)
            if(kind!="app" || showAppLabel || bitmap==null) canvas.drawRect(bounds,overlay)
            if (kind == "media" && bitmap == null) {
                iconPaint.color = accent; iconPaint.alpha = if (winter) 230 else 125
                canvas.drawPath(playPath,iconPaint); iconPaint.alpha = 255
            }
        }
        if (action) {
            if (winter) {
                titlePaint.color = if (light) HomePalette.NIGHT else HomePalette.SNOW
                subPaint.color = if (light) HomePalette.WINTER_PANEL else HomePalette.FROST
            }
            if (isSelected) {
                val cx = width * .5f
                canvas.drawRoundRect(cx - dp(10f), height - dp(6f), cx + dp(10f), height - dp(3.5f),
                    dp(1.25f), dp(1.25f), progressPaint)
            }
            drawAction(canvas)
        }
        else if(kind!="app" || showAppLabel || artwork==null) {
            val baseline = height - dp(if (displaySubtitle.isBlank()) 15f else 30f)
            canvas.drawText(displayTitle,dp(14f),baseline,titlePaint)
            if (displaySubtitle.isNotBlank()) canvas.drawText(displaySubtitle,dp(14f),height-dp(13f),subPaint)
        }
        if (badge.isNotBlank()) {
            badgeRect.set(width-badgeWidth-dp(10f),dp(10f),width-dp(10f),dp(29f))
            canvas.drawRoundRect(badgeRect,dp(6f),dp(6f),badgeFill)
            canvas.drawText(badge,badgeRect.left+dp(7f),dp(23f),badgePaint)
        }
        if (progress > 0f && winter) {
            val start = dp(14f)
            val end = width - start
            val radius = dp(1.5f)
            canvas.drawRoundRect(start,height-dp(8f),end,height-dp(5f),radius,radius,progressTrack)
            canvas.drawRoundRect(start,height-dp(8f),start+(end-start)*progress,height-dp(5f),radius,radius,progressPaint)
        } else if (progress > 0f) canvas.drawRect(0f,height-dp(3f),width*progress,height.toFloat(),progressPaint)
    }

    /** Text and paths are prepared on binding or resize, never on a focus animation frame. */
    private inner class WatchCard {
        private val poster = RectF()
        private var inset = dp(14f)
        private var right = 0f
        private val headerY = dp(19f)
        private val siteX get() = inset + dp(27f)
        private val heading = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val detail = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val timing = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val panel = Paint()
        private val symbol = Path()
        private lateinit var lines: StaticLayout
        private var site = ""
        private var time = ""
        private var titleY = 0f
        private var baselineOffset = 0f

        fun update() {
            panel.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(),
                if (winter) 0xff244668.toInt() else 0xff34373d.toInt(),
                if (winter) 0xff0c1c33.toInt() else 0xff181b21.toInt(), Shader.TileMode.CLAMP)
            val bitmap = artwork?.takeUnless { it.isRecycled }
            if (bitmap != null) {
                val posterWidth = min(height * .64f, max(dp(42f), width - dp(190f)))
                poster.set(0f, 0f, posterWidth, height.toFloat())
                val factor = max(posterWidth / bitmap.width, height.toFloat() / bitmap.height)
                val sw = (posterWidth / factor).toInt().coerceIn(1, bitmap.width)
                val sh = (height / factor).toInt().coerceIn(1, bitmap.height)
                val left = (bitmap.width - sw) / 2
                val top = (bitmap.height - sh) / 2
                imageSource.set(left, top, left + sw, top + sh)
            } else poster.setEmpty()
            val padding = if (bitmap != null) dp(11f) else dp(14f)
            inset = poster.right + padding
            right = width - padding
            val available = (right - inset).toInt().coerceAtLeast(1)
            detail.typeface = subPaint.typeface
            detail.textSize = dp(if (largeText) 14f else 12.5f)
            baselineOffset = -(detail.ascent() + detail.descent()) / 2
            site = TextUtils.ellipsize(badge, detail, (right - siteX).coerceAtLeast(0f), TextUtils.TruncateAt.MIDDLE).toString()
            timing.set(detail)
            time = watchSubtitle
            if (timing.measureText(time) > available && completed) time = time.replace("  ·  ", " · ")
            if (timing.measureText(time) > available) timing.typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            time = TextUtils.ellipsize(time, timing, available.toFloat(), TextUtils.TruncateAt.MIDDLE).toString()

            val flat = title.replace('\n', ' ').replace('\r', ' ')
            val text = if (episodeLabel.isNotBlank() && flat.endsWith("  ·  $episodeLabel")) {
                heading.textSize = dp(if (largeText) 16f else 14f)
                val series = flat.removeSuffix("  ·  $episodeLabel")
                if (heading.measureText(series) <= available && heading.measureText(episodeLabel) <= available)
                    "$series\n$episodeLabel" else flat
            } else flat
            val titleHeight = height - dp(67f)
            heading.typeface = titlePaint.typeface
            for (size in (if (largeText) 18 downTo 16 else 16 downTo 14)) {
                heading.textSize = dp(size.toFloat())
                lines = StaticLayout.Builder.obtain(text, 0, text.length, heading, available)
                    .setIncludePad(false).setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build()
                if (lines.height <= titleHeight && lines.getEllipsisCount(lines.lineCount - 1) == 0) break
            }
            titleY = dp(31f) + (titleHeight - lines.height) / 2

            val cx = inset + dp(10f)
            symbol.rewind()
            if (completed) {
                symbol.moveTo(cx - dp(4.5f), headerY)
                symbol.lineTo(cx - dp(1.3f), headerY + dp(3.2f))
                symbol.lineTo(cx + dp(4.7f), headerY - dp(3.4f))
            } else if (subtitle == "Смотреть позже") {
                symbol.moveTo(cx - dp(3.7f), headerY - dp(5f))
                symbol.rLineTo(dp(7.4f), 0f)
                symbol.rLineTo(0f, dp(10f))
                symbol.rLineTo(-dp(3.7f), -dp(2.7f))
                symbol.rLineTo(-dp(3.7f), dp(2.7f))
                symbol.close()
            } else {
                symbol.moveTo(cx - dp(2.6f), headerY - dp(4.6f))
                symbol.lineTo(cx + dp(4.8f), headerY)
                symbol.lineTo(cx - dp(2.6f), headerY + dp(4.6f))
                symbol.close()
            }
        }

        fun draw(canvas: Canvas) {
            val ink = if (winter) HomePalette.NIGHT else HomePalette.BACKGROUND
            val paper = if (winter) HomePalette.SNOW else HomePalette.TEXT
            val color = when {
                highlighted && completed -> 0xff126452.toInt()
                highlighted -> if (winter) 0xff16497e.toInt() else ink
                completed -> 0xff8de6ce.toInt()
                else -> accent
            }
            if (highlighted) canvas.drawColor(paper) else canvas.drawRect(bounds, panel)
            val bitmap = artwork
            if (bitmap != null && !bitmap.isRecycled && !poster.isEmpty) {
                canvas.save()
                canvas.clipRect(poster)
                val zoom = 1f + (scaleX - 1f) * 1.35f
                canvas.scale(zoom, zoom, poster.centerX(), poster.centerY())
                canvas.drawBitmap(bitmap, imageSource, poster, imagePaint)
                canvas.restore()
            }
            paint.color = color
            canvas.drawCircle(inset + dp(10f), headerY, dp(10f), paint)
            paint.color = if (highlighted) paper else ink
            if (completed) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(2f)
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
            }
            canvas.drawPath(symbol, paint)
            paint.style = Paint.Style.FILL
            detail.color = if (highlighted) ink else if (winter) HomePalette.FROST else HomePalette.MUTED
            canvas.drawText(site, siteX, headerY + baselineOffset, detail)
            heading.color = if (highlighted) ink else paper
            canvas.save()
            canvas.translate(inset, titleY)
            lines.draw(canvas)
            canvas.restore()
            timing.color = heading.color
            canvas.drawText(time, inset, height - dp(27f) + baselineOffset, timing)

            if (subtitle == "Смотреть позже") return
            val top = height - dp(14f)
            val bottom = height - dp(10f)
            val radius = dp(2f)
            paint.color = if (highlighted) 0x33071327 else 0x3dffffff
            canvas.drawRoundRect(inset, top, right, bottom, radius, radius, paint)
            val fraction = if (completed) 1f else progress
            paint.color = color
            canvas.drawRoundRect(inset, top, inset + (right - inset) * fraction, bottom, radius, radius, paint)
        }
    }

    private fun drawAction(canvas: Canvas) {
        val cx = width / 2f
        val hasSubtitle = displaySubtitle.isNotBlank()
        if (kind == "input") {
            val top = height*.22f
            iconPaint.color = when {
                winter && highlighted -> HomePalette.NIGHT
                winter -> HomePalette.FROST
                highlighted -> accent
                else -> HomePalette.MUTED
            }
            iconRect.set(cx-dp(18f),top,cx+dp(18f),top+dp(22f))
            canvas.drawRoundRect(iconRect,dp(3f),dp(3f),iconPaint)
            canvas.drawLine(cx,top+dp(23f),cx,top+dp(28f),iconPaint)
            canvas.drawLine(cx-dp(8f),top+dp(29f),cx+dp(8f),top+dp(29f),iconPaint)
        }
        val baseline = if (kind == "input") height*.72f else height*.5f + if (hasSubtitle) 0f else dp(5f)
        avatar?.draw(canvas)
        val start = if (avatar != null) dp(35f) else cx-titlePaint.measureText(displayTitle)/2
        canvas.drawText(displayTitle,start,baseline,titlePaint)
        if (hasSubtitle) canvas.drawText(displaySubtitle,cx-subPaint.measureText(displaySubtitle)/2,baseline+dp(20f),subPaint)
    }
    override fun onDetachedFromWindow() { animate().cancel(); super.onDetachedFromWindow() }
}
