package dev.discplayer.library

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Where a disc was left off. [title] is the libVLC title index. */
data class ResumePoint(val title: Int, val timeMs: Long, val lengthMs: Long, val withMenus: Boolean, val updatedAt: Long) {
    val progress: Float get() = if (lengthMs > 0) (timeMs.toFloat() / lengthMs).coerceIn(0f, 1f) else 0f
}

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("discplayer", Context.MODE_PRIVATE)

    // ---- settings ----
    var matchFrameRate: Boolean
        get() = prefs.getBoolean("match_frame_rate", true)
        set(v) = prefs.edit().putBoolean("match_frame_rate", v).apply()

    /** Bitstream Dolby/DTS to an AV receiver / soundbar instead of decoding on the TV. */
    var audioPassthrough: Boolean
        get() = prefs.getBoolean("audio_passthrough", false)
        set(v) = prefs.edit().putBoolean("audio_passthrough", v).apply()

    var verboseLogging: Boolean
        get() = prefs.getBoolean("verbose_logging", false)
        set(v) = prefs.edit().putBoolean("verbose_logging", v).apply()

    // ---- resume points ----
    fun resume(disc: Disc): ResumePoint? {
        val raw = prefs.getString("resume:" + disc.id, null) ?: return null
        return try {
            val o = JSONObject(raw)
            ResumePoint(o.getInt("t"), o.getLong("ms"), o.optLong("len"), o.optBoolean("menus"), o.optLong("at"))
        } catch (_: Exception) { null }
    }

    fun saveResume(disc: Disc, p: ResumePoint) {
        val o = JSONObject().put("t", p.title).put("ms", p.timeMs).put("len", p.lengthMs)
            .put("menus", p.withMenus).put("at", p.updatedAt)
        prefs.edit().putString("resume:" + disc.id, o.toString()).apply()
    }

    fun clearResume(disc: Disc) = prefs.edit().remove("resume:" + disc.id).apply()

    // ---- disc titles (from TitleProbe; keyed by the disc's modification time so a replaced backup is probed again) ----
    private fun titlesKey(disc: Disc) = "titles:" + disc.id + "@" + java.io.File(disc.path).lastModified()

    fun titles(disc: Disc): List<DiscTitle>? {
        val raw = prefs.getString(titlesKey(disc), null) ?: return null
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i -> arr.getJSONObject(i).let { DiscTitle(it.getInt("i"), it.getLong("ms"), it.getBoolean("menu"), it.optInt("pl", -1)) } }
        } catch (_: Exception) { null }
    }

    fun saveTitles(disc: Disc, titles: List<DiscTitle>) {
        val arr = JSONArray()
        titles.forEach { arr.put(JSONObject().put("i", it.index).put("ms", it.durationMs).put("menu", it.isMenu).put("pl", it.playlist)) }
        prefs.edit().putString(titlesKey(disc), arr.toString()).apply()
    }

    /** libVLC title indices of the episodes, if this is a TV disc whose titles are known. */
    fun episodes(disc: Disc): List<Int> = titles(disc)?.let { Episodes.detect(it) } ?: emptyList()

    // ---- library cache (instant start-up before the rescan finishes) ----
    fun cachedLibrary(): List<Disc> {
        val raw = prefs.getString("library", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Disc(
                    path = o.getString("path"), title = o.getString("title"),
                    type = DiscType.valueOf(o.getString("type")), hasJavaMenus = o.getBoolean("bdj"),
                    coverPath = o.optString("cover").ifEmpty { null },
                    backdropPath = o.optString("backdrop").ifEmpty { null },
                    volumeName = o.optString("volume"),
                )
            }
        } catch (_: Exception) { emptyList() }
    }

    fun saveLibrary(discs: List<Disc>) {
        val arr = JSONArray()
        discs.forEach { d ->
            arr.put(JSONObject().put("path", d.path).put("title", d.title).put("type", d.type.name)
                .put("bdj", d.hasJavaMenus).put("cover", d.coverPath ?: "").put("backdrop", d.backdropPath ?: "")
                .put("volume", d.volumeName))
        }
        prefs.edit().putString("library", arr.toString()).apply()
    }
}
