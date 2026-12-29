package app.momiji.tv

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.WebView
import kotlin.math.min

/** D-pad cursor movement, edge scrolling and clicks for WebView and custom video surfaces. */
class BrowserPointer(
    private val web: WebView,
    private val cursor: CursorView,
    private val fullscreen: () -> View?,
    private val canTap: () -> Boolean,
    private val swallowRelease: () -> Unit,
    private val menu: () -> Unit
) {
    private val density = web.resources.displayMetrics.density
    private var lastFrameAt = 0L
    private val held = BooleanArray(4)
    private val heldSince = LongArray(4)
    private val lastArrow = LongArray(4)
    private var ticking = false
    private var topPushSince = 0L
    private val vFactor by lazy { ViewConfiguration.get(web.context).scaledVerticalScrollFactor }
    private val hFactor by lazy { ViewConfiguration.get(web.context).scaledHorizontalScrollFactor }

    private val ticker = object : Runnable {
        override fun run() {
            if (held.none { it }) {
                ticking = false
                lastFrameAt = 0L
                return
            }
            step()
            cursor.postOnAnimation(this)
        }
    }

    fun reset() {
        held.fill(false)
        ticking = false
        lastFrameAt = 0L
        topPushSince = 0L
        cursor.removeCallbacks(ticker)
        cursor.setPressedLook(false)
    }

    fun arrow(e: KeyEvent): Boolean {
        val i = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> LEFT
            KeyEvent.KEYCODE_DPAD_UP -> UP
            KeyEvent.KEYCODE_DPAD_RIGHT -> RIGHT
            else -> DOWN
        }
        val now = SystemClock.uptimeMillis()
        if (e.action == KeyEvent.ACTION_DOWN) {
            if (!held[i]) {
                if (now - lastArrow[i] > REPRESS) {
                    heldSince[i] = now
                    nudge(i)
                }
                held[i] = true
                if (!ticking) {
                    ticking = true
                    cursor.postOnAnimation(ticker)
                }
            }
            lastArrow[i] = now
            cursor.show()
        } else if (e.action == KeyEvent.ACTION_UP) {
            held[i] = false
            lastArrow[i] = now
            cursor.scheduleHide()
        }
        return true
    }

    private fun nudge(i: Int) {
        val n = NUDGE * density
        when (i) {
            LEFT -> move(-n, 0f)
            UP -> move(0f, -n)
            RIGHT -> move(n, 0f)
            else -> move(0f, n)
        }
    }

    private fun step() {
        val now = SystemClock.uptimeMillis()
        val frame = if (lastFrameAt == 0L) 1f else (now - lastFrameAt).coerceIn(0L, 40L) / (1000f / 60f)
        lastFrameAt = now
        var dx = 0f
        var dy = 0f
        for (i in 0..3) {
            if (!held[i]) continue
            val t = now - heldSince[i] - HOLD_DELAY
            if (t <= 0) continue
            val v = min(MAX_SPEED, BASE_SPEED + t * ACCEL) * density * frame
            when (i) {
                LEFT -> dx -= v
                UP -> dy -= v
                RIGHT -> dx += v
                else -> dy += v
            }
        }
        if (dx != 0f || dy != 0f) move(dx, dy)
    }

    private fun move(dx: Float, dy: Float) {
        if (cursor.width <= 0 || cursor.height <= 0) return
        val x = cursor.cx + dx
        val y = cursor.cy + dy
        val nx = x.coerceIn(0f, cursor.width - 1f)
        val ny = y.coerceIn(0f, cursor.height - 1f)
        cursor.moveTo(nx, ny)
        motionEvent(MotionEvent.ACTION_HOVER_MOVE, nx, ny)
        val sx = x - nx
        val sy = y - ny
        if (sx != 0f || sy != 0f) motionEvent(MotionEvent.ACTION_SCROLL, nx, ny, -sy / vFactor, sx / hFactor)
        if (sy < 0f && web.scrollY == 0 && fullscreen() == null) {
            val now = SystemClock.uptimeMillis()
            if (topPushSince == 0L) topPushSince = now
            else if (now - topPushSince > TOP_PUSH) menu()
        } else {
            topPushSince = 0L
        }
    }

    fun page(dir: Int) {
        cursor.show()
        motionEvent(MotionEvent.ACTION_SCROLL, cursor.cx, cursor.cy, -dir * cursor.height * 0.8f / vFactor)
    }

    fun ok(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            if (e.repeatCount == 0) {
                cursor.show()
                cursor.setPressedLook(true)
            } else if (e.isLongPress || e.eventTime - e.downTime >= LONG_PRESS) {
                swallowRelease()
                cursor.setPressedLook(false)
                menu()
            }
        } else if (e.action == KeyEvent.ACTION_UP) {
            cursor.setPressedLook(false)
            if (!e.isCanceled) {
                if (e.eventTime - e.downTime >= LONG_PRESS) menu() else tap()
            }
        }
        return true
    }

    fun target(): View = fullscreen() ?: web

    private fun tap() {
        val v = target()
        if (v === web) web.requestFocusFromTouch()
        val x = cursor.cx
        val y = cursor.cy
        val down = SystemClock.uptimeMillis()
        touch(v, MotionEvent.ACTION_DOWN, down, x, y)
        cursor.postDelayed({ if (canTap() && target() === v) touch(v, MotionEvent.ACTION_UP, down, x, y) }, 40)
    }

    fun touch(v: View, action: Int, down: Long, x: Float, y: Float) {
        val ev = motion(action, down, x, y, InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.TOOL_TYPE_FINGER)
        v.dispatchTouchEvent(ev)
        ev.recycle()
    }

    fun motionEvent(action: Int, x: Float, y: Float, v: Float = 0f, h: Float = 0f) {
        val ev = motion(action, SystemClock.uptimeMillis(), x, y, InputDevice.SOURCE_MOUSE, MotionEvent.TOOL_TYPE_MOUSE, v, h)
        target().dispatchGenericMotionEvent(ev)
        ev.recycle()
    }

    private fun motion(action: Int, down: Long, x: Float, y: Float, source: Int, tool: Int, v: Float = 0f, h: Float = 0f): MotionEvent {
        val props = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = tool
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = 1f
            size = 1f
            if (v != 0f) setAxisValue(MotionEvent.AXIS_VSCROLL, v)
            if (h != 0f) setAxisValue(MotionEvent.AXIS_HSCROLL, h)
        }
        return MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, source, 0)
    }

    companion object {
        const val LEFT = 0
        const val UP = 1
        const val RIGHT = 2
        const val DOWN = 3
        const val HOLD_DELAY = 200L
        const val REPRESS = 150L
        const val BASE_SPEED = 3f
        const val ACCEL = 0.012f
        const val MAX_SPEED = 15f
        const val NUDGE = 7f
        const val LONG_PRESS = 550L
        const val TOP_PUSH = 1000L
    }
}
