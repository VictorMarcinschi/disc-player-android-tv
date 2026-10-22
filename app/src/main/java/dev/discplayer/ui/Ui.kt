package dev.discplayer.ui

import android.content.Context
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import dev.discplayer.R
import dev.discplayer.library.Disc
import dev.discplayer.library.DiscType
import dev.discplayer.library.ResumePoint

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

fun View.roundCorners(radiusPx: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
    }
    clipToOutline = true
}

fun fillBadges(container: LinearLayout, disc: Disc) {
    container.removeAllViews()
    val ctx = container.context
    fun pill(text: String, accent: Boolean = false) {
        val tv = TextView(ctx, null, 0, R.style.Pill)
        tv.text = text
        if (accent) {
            tv.setBackgroundResource(R.drawable.pill_accent)
            tv.setTextColor(ContextCompat.getColor(ctx, R.color.bg))
        }
        container.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = ctx.dp(8)
        })
    }
    pill(disc.type.label, accent = disc.type == DiscType.UHD)
    if (disc.type == DiscType.UHD) pill("HDR")
    pill(if (disc.supportsMenus) "DISC MENUS" else "JAVA MENUS")
    if (disc.volumeName.isNotBlank()) pill(disc.volumeName.uppercase())
}

fun describe(disc: Disc, resume: ResumePoint?): String {
    val parts = mutableListOf<String>()
    if (resume != null) parts += "Resume at ${formatTime(resume.timeMs)}" +
        (if (resume.lengthMs > 0) " of ${formatTime(resume.lengthMs)}" else "")
    parts += when {
        disc.type == DiscType.DVD -> "Plays with the original DVD menus."
        disc.supportsMenus -> "Plays with the original Blu-ray menus."
        else -> "This disc uses Java (BD-J) menus, which can't run on Android. It plays the main feature, and titles, chapters, audio and subtitles are in the player menu."
    }
    return parts.joinToString("\n")
}
