package dev.discplayer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import android.widget.ImageView
import dev.discplayer.library.Disc
import dev.discplayer.library.DiscType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object Images {
    private val cache = object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun load(scope: CoroutineScope, view: ImageView, path: String?, targetWidth: Int, fallback: () -> Drawable): Job? {
        (view.tag as? Job)?.cancel()
        if (path == null) { view.setImageDrawable(fallback()); return null }
        val key = "$path@$targetWidth"
        cache.get(key)?.let { view.setImageBitmap(it); return null }
        view.setImageDrawable(fallback())
        val job = scope.launch {
            val bmp = withContext(Dispatchers.IO) { decode(path, targetWidth) }
            if (bmp != null) {
                cache.put(key, bmp)
                view.setImageBitmap(bmp)
                view.alpha = 0f
                view.animate().alpha(1f).setDuration(180).start()
            }
        }
        view.tag = job
        return job
    }

    private fun decode(path: String, targetWidth: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    } catch (t: Throwable) { null }
}

/** Typographic poster used when a disc has no artwork. Colour is derived from the title. */
class PosterDrawable(private val disc: Disc) : Drawable() {
    private val hue = ((disc.title.hashCode() and 0x7fffffff) % 360).toFloat()
    private val bg = Paint()
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xB3FFFFFF.toInt()
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.18f
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val top = Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.42f))
        val bottom = Color.HSVToColor(floatArrayOf((hue + 40) % 360, 0.65f, 0.12f))
        bg.shader = LinearGradient(0f, 0f, b.width() * 0.4f, b.height().toFloat(), top, bottom, Shader.TileMode.CLAMP)
        canvas.drawRect(b, bg)
        val pad = b.width() * 0.09f
        textPaint.textSize = b.width() * 0.12f
        val layout = StaticLayout.Builder.obtain(disc.title, 0, disc.title.length, textPaint, (b.width() - 2 * pad).toInt())
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(5).setLineSpacing(0f, 0.95f).build()
        canvas.save()
        canvas.translate(b.left + pad, b.bottom - pad - layout.height)
        layout.draw(canvas)
        canvas.restore()
        badgePaint.textSize = b.width() * 0.055f
        canvas.drawText(disc.type.label, b.left + pad, b.top + pad + badgePaint.textSize, badgePaint)
        if (disc.type == DiscType.UHD) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE8B04A.toInt() }
            canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.top + b.height() * 0.012f, p)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
