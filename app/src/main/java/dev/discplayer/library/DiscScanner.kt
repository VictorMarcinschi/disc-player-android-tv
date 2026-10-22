package dev.discplayer.library

import android.content.Context
import android.os.storage.StorageManager
import android.util.Log
import java.io.File

private const val TAG = "BDP.Scanner"
private const val MAX_DEPTH = 4

object DiscScanner {

    /** Mounted removable volumes (USB HDDs) plus internal storage. */
    fun volumes(context: Context): List<Pair<String, File>> {
        val result = linkedMapOf<String, Pair<String, File>>()
        val sm = context.getSystemService(StorageManager::class.java)
        try {
            for (v in sm.storageVolumes) {
                // StorageVolume.getDirectory() is API 30; on Android 10 use the hidden getPathFile().
                val dir: File? = try {
                    if (android.os.Build.VERSION.SDK_INT >= 30) v.directory
                    else v.javaClass.getMethod("getPathFile").invoke(v) as? File
                } catch (t: Throwable) { null }
                if (dir != null && dir.canRead()) {
                    result[dir.absolutePath] = (v.getDescription(context) ?: dir.name) to dir
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "StorageManager enumeration failed", t)
        }
        // Fallback: anything readable under /storage (USB drives show up as /storage/XXXX-XXXX).
        File("/storage").listFiles()?.forEach { f ->
            if (f.name != "self" && f.name != "emulated" && f.canRead() && f.absolutePath !in result) {
                result[f.absolutePath] = f.name to f
            }
        }
        Log.i(TAG, "Volumes: " + result.values.joinToString { "${it.first}=${it.second}" })
        return result.values.toList()
    }

    fun scanAll(context: Context): List<Disc> {
        val discs = mutableListOf<Disc>()
        for ((name, root) in volumes(context)) {
            val before = discs.size
            walk(root, 0, name, discs)
            Log.i(TAG, "Volume $name ($root): ${discs.size - before} discs")
        }
        return discs.sortedBy { it.title.lowercase() }
    }

    private fun walk(dir: File, depth: Int, volume: String, out: MutableList<Disc>) {
        identify(dir, volume)?.let { out += it; return }
        if (depth >= MAX_DEPTH) return
        val children = dir.listFiles() ?: return
        for (c in children) {
            if (!c.isDirectory || c.name.startsWith(".") || c.name.startsWith("$")) continue
            if (c.name.equals("System Volume Information", true) || c.name.equals("LOST.DIR", true)) continue
            walk(c, depth + 1, volume, out)
        }
    }

    /** Returns a Disc if [dir] is the root of a disc backup. */
    fun identify(dir: File, volume: String = ""): Disc? {
        val bdmv = child(dir, "BDMV")
        val index = bdmv?.let { child(it, "index.bdmv") }
        if (bdmv != null && index != null) {
            val uhd = readIndexVersion(index) == "0300"
            val jar = child(bdmv, "JAR")
            val bdjo = child(bdmv, "BDJO")
            val hasJava = (jar?.list()?.isNotEmpty() == true) || (bdjo?.list()?.isNotEmpty() == true)
            val metaTitle = readBdmtTitle(bdmv)
            val cover = userImage(dir, "poster", "cover", "folder") ?: largestMetaImage(bdmv)
            return Disc(
                path = dir.absolutePath,
                title = metaTitle ?: prettify(dir.name),
                type = if (uhd) DiscType.UHD else DiscType.BLURAY,
                hasJavaMenus = hasJava,
                coverPath = cover,
                backdropPath = userImage(dir, "fanart", "backdrop", "background") ?: cover,
                volumeName = volume,
            )
        }
        val videoTs = child(dir, "VIDEO_TS")
        if (videoTs != null && child(videoTs, "VIDEO_TS.IFO") != null) {
            val cover = userImage(dir, "poster", "cover", "folder")
            return Disc(
                path = dir.absolutePath,
                title = prettify(dir.name),
                type = DiscType.DVD,
                hasJavaMenus = false,
                coverPath = cover,
                backdropPath = userImage(dir, "fanart", "backdrop", "background") ?: cover,
                volumeName = volume,
            )
        }
        return null
    }

    private fun child(dir: File, name: String): File? {
        val exact = File(dir, name)
        if (exact.exists()) return exact
        return dir.listFiles()?.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    /** index.bdmv starts with "INDX" + 4-char version: 0100/0200 = Blu-ray, 0300 = UHD Blu-ray. */
    private fun readIndexVersion(index: File): String? = try {
        index.inputStream().use { s ->
            val b = ByteArray(8)
            if (s.read(b) == 8 && String(b, 0, 4, Charsets.US_ASCII) == "INDX") String(b, 4, 4, Charsets.US_ASCII) else null
        }
    } catch (t: Throwable) { null }

    /** Many Blu-rays carry a disc title in BDMV/META/DL/bdmt_<lang>.xml. */
    private fun readBdmtTitle(bdmv: File): String? {
        val dl = child(bdmv, "META")?.let { child(it, "DL") } ?: return null
        val files = dl.listFiles { f -> f.name.startsWith("bdmt_", true) && f.name.endsWith(".xml", true) } ?: return null
        val preferred = files.sortedBy { if (it.name.contains("eng", true)) 0 else 1 }
        for (f in preferred) {
            try {
                val text = f.readText()
                val m = Regex("<di:name>\\s*(.*?)\\s*</di:name>", RegexOption.DOT_MATCHES_ALL).find(text)
                val name = m?.groupValues?.get(1)?.trim()
                if (!name.isNullOrBlank()) return unescapeXml(name)
            } catch (_: Throwable) {}
        }
        return null
    }

    private fun largestMetaImage(bdmv: File): String? {
        val dl = child(bdmv, "META")?.let { child(it, "DL") } ?: return null
        return dl.listFiles { f -> f.name.endsWith(".jpg", true) || f.name.endsWith(".png", true) }
            ?.maxByOrNull { it.length() }?.absolutePath
    }

    private fun userImage(dir: File, vararg bases: String): String? {
        val files = dir.listFiles() ?: return null
        for (b in bases) {
            files.firstOrNull { f ->
                val n = f.name.lowercase()
                n == "$b.jpg" || n == "$b.jpeg" || n == "$b.png" || n == "$b.webp"
            }?.let { return it.absolutePath }
        }
        return null
    }

    private fun unescapeXml(s: String) = s.replace("&amp;", "&").replace("&apos;", "'")
        .replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">")

    /** "THE_DARK_KNIGHT" -> "The Dark Knight" */
    fun prettify(raw: String): String {
        val s = raw.replace('_', ' ').replace('.', ' ').trim().replace(Regex("\\s+"), " ")
        if (s.any { it.isLowerCase() }) return s
        return s.lowercase().split(' ').joinToString(" ") { w ->
            if (w.length <= 3 && w.all { it.isLetter() } && w in setOf("ii", "iii", "iv", "vi", "vii")) w.uppercase()
            else w.replaceFirstChar { it.titlecase() }
        }
    }
}
