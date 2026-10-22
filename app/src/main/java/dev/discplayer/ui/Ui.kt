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

fun fillBadges(container: LinearLayout, disc: Disc, episodes: Int = 0) {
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
    if (episodes > 0) pill("$episodes EPISODES")
    if (disc.type != DiscType.MKV) pill(if (disc.supportsMenus) "DISC MENUS" else "JAVA MENUS")
    if (disc.volumeName.isNotBlank()) pill(disc.volumeName.uppercase())
}

/** [episodes]: libVLC title indices of a TV disc's episodes (empty for films). */
fun describe(disc: Disc, resume: ResumePoint?, episodes: List<Int> = emptyList()): String {
    val parts = mutableListOf<String>()
    val ep = resume?.let { episodes.indexOf(it.title) } ?: -1
    if (resume != null) parts += when {
        ep >= 0 && resume.timeMs == 0L -> "Next up: episode ${ep + 1}"
        else -> (if (ep >= 0) "Resume episode ${ep + 1} at " else "Resume at ") + formatTime(resume.timeMs) +
            (if (resume.lengthMs > 0) " of ${formatTime(resume.lengthMs)}" else "")
    }
    parts += when {
        episodes.isNotEmpty() && disc.type == DiscType.MKV -> "${episodes.size} episodes as video files. Play them all in a row or pick one."
        episodes.isNotEmpty() && disc.supportsMenus -> "${episodes.size} episodes. Play them all in a row, pick one, or use the disc's own menu."
        episodes.isNotEmpty() -> "${episodes.size} episodes. Play them all in a row or pick one. This disc's Java (BD-J) menus can't run on Android."
        disc.type == DiscType.MKV -> "Video files (no disc menus). Plays the main video; the other files are under Titles in the player."
        disc.type == DiscType.DVD -> "Plays with the original DVD menus."
        disc.supportsMenus -> "Plays with the original Blu-ray menus."
        else -> "This disc uses Java (BD-J) menus, which can't run on Android. It plays the main video, and titles, chapters, audio and subtitles are in the player menu."
    }
    return parts.joinToString("\n")
}
