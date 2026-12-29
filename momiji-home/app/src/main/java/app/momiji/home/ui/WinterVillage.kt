package app.momiji.home.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.max
import kotlin.math.sin

/** Anchors in the 1672 × 941 original. Shared gradients keep this within AmbientView's budget. */
internal class WinterVillage {
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 1f, intArrayOf(0xffffe689.toInt(), 0x77ffac43, 0x00fe7d28), null, Shader.TileMode.CLAMP)
    }
    private val steam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 1f, 0xffd1def9.toInt(), 0x00c9e8ff, Shader.TileMode.CLAMP)
    }
    // Lantern, upper window, bridge lamps and the low houses by the river.
    private val lamps = floatArrayOf(
        1608f, 275f, 94f, 1654f, 412f, 52f, 1112f, 640f, 34f, 1067f, 685f, 25f,
        1020f, 685f, 20f, 785f, 676f, 22f, 720f, 688f, 26f, 570f, 708f, 27f,
        503f, 702f, 18f, 636f, 653f, 27f, 551f, 585f, 30f, 835f, 568f, 13f
    )
    private var phase = 0f

    fun advance(dt: Float) {
        phase += dt
        if (phase >= 60f) phase -= 60f
    }

    fun draw(canvas: Canvas, width: Float, height: Float, intensity: Int) {
        val scale = max(width / 1672f, height / 941f)
        canvas.save()
        canvas.translate((width - 1672f * scale) / 2, (height - 941f * scale) / 2)
        canvas.scale(scale, scale)
        val amount = .72f + .20f * intensity
        val angle = phase * .10471976f
        for (i in lamps.indices step 3) {
            val light = 52f + 26f * sin(angle * (8 + i % 7) + i) + 10f * sin(angle * 27 + i * .7f)
            glow.alpha = (light * amount).toInt()
            val radius = lamps[i + 2]
            puff(canvas, lamps[i], lamps[i + 1], radius, radius, glow)
        }
        chimney(canvas, 732f, 548f, 76f, 1f, phase / 6f, amount)
        chimney(canvas, 1074f, 581f, 104f, -1f, phase / 7.5f, amount)
        canvas.restore()
    }

    private fun chimney(canvas: Canvas, x: Float, y: Float, rise: Float, direction: Float, cycle: Float, amount: Float) {
        for (i in 0 until 9) {
            val age = (cycle + i / 9f) % 1f
            val radius = (5f + age * 20f) * rise / 90f
            val drift = direction * (14f + 9f * sin(age * 10f + cycle * 6.283185f)) * age
            steam.alpha = (amount * sin(age * 3.141593f) * 49f).toInt()
            puff(canvas, x + drift, y - age * rise, radius, radius * 1.43f, steam)
        }
    }

    private fun puff(canvas: Canvas, x: Float, y: Float, rx: Float, ry: Float, paint: Paint) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(rx, ry)
        canvas.drawCircle(0f, 0f, 1f, paint)
        canvas.restore()
    }
}
