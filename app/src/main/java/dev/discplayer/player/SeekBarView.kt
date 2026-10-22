package dev.discplayer.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** Thin cinema-style progress bar with chapter ticks; grows and shows a knob when focused. */
class SeekBarView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var lengthMs: Long = 0; set(v) { field = v; invalidate() }
    var timeMs: Long = 0; set(v) { field = v; invalidate() }
    /** When non-null, a pending seek target shown as a ghost position. */
    var pendingMs: Long? = null; set(v) { field = v; invalidate() }
    var chapterOffsets: List<Long> = emptyList(); set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40FFFFFF }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE8B04A.toInt() }
    private val ghost = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt() }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt() }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val r = RectF()

    init { isFocusable = true }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val h = if (isFocused) 6 * d else 3 * d
        val cy = height / 2f
        val w = width.toFloat()
        r.set(0f, cy - h / 2, w, cy + h / 2)
        canvas.drawRoundRect(r, h, h, track)
        if (lengthMs <= 0) return
        val frac = (timeMs.toFloat() / lengthMs).coerceIn(0f, 1f)
        r.set(0f, cy - h / 2, w * frac, cy + h / 2)
        canvas.drawRoundRect(r, h, h, fill)
        for (off in chapterOffsets) {
            if (off <= 0) continue
            val x = w * (off.toFloat() / lengthMs)
            canvas.drawRect(x - d, cy - h / 2, x + d, cy + h / 2, tick)
        }
        pendingMs?.let {
            val x = w * (it.toFloat() / lengthMs).coerceIn(0f, 1f)
            canvas.drawCircle(x, cy, 7 * d, ghost)
        }
        if (isFocused) canvas.drawCircle(w * frac, cy, 8 * d, knob)
    }
}
