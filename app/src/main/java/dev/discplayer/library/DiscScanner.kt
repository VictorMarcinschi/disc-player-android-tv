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
            if (c.name.startsWith(".") || c.name.startsWith("$")) continue   // also skips macOS "._" sidecars
            if (c.isFile) {
                if (c.name.endsWith(".iso", true)) identifyIso(c, volume)?.let { out += it }
                continue
            }
            if (c.name.equals("System Volume Information", true) || c.name.equals("LOST.DIR", true)) continue
            walk(c, depth + 1, volume, out)
        }
    }

    /** Returns a Disc if [dir] is the root of a disc backup, or a disc image (.iso). */
    fun identify(dir: File, volume: String = ""): Disc? {
        if (dir.isFile) return identifyIso(dir, volume)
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
                title = metaTitle?.let { if (it.any(Char::isLowerCase)) it else prettify(it) } ?: prettify(dir.name),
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

    /**
     * A disc image. libVLC opens these directly (dvd:// and bluray:// read ISO files).
     * The type comes from the ISO9660 root directory; Blu-ray images are often UDF-only,
     * so an image without a VIDEO_TS entry that is too big for a DVD counts as a Blu-ray.
     */
    private fun identifyIso(iso: File, volume: String): Disc? {
        val root = try { iso9660RootNames(iso) } catch (t: Throwable) { Log.w(TAG, "Can't read $iso", t); null } ?: emptySet()
        val type = when {
            "VIDEO_TS" in root -> DiscType.DVD
            "BDMV" in root || iso.length() > 9_500_000_000L -> if (iso.length() > 52_000_000_000L) DiscType.UHD else DiscType.BLURAY
            else -> { Log.i(TAG, "Not a disc image: $iso (root=$root)"); return null }
        }
        val base = iso.nameWithoutExtension
        val cover = siblingImage(iso, "", "-poster", "-cover") ?: userImage(iso.parentFile!!, "poster", "cover", "folder")
        return Disc(
            path = iso.absolutePath,
            title = isoTitle(iso),
            type = type,
            // Without reading UDF we can't see BDMV/JAR; most commercial Blu-rays use Java menus.
            hasJavaMenus = type != DiscType.DVD,
            coverPath = cover,
            backdropPath = siblingImage(iso, "-fanart", "-backdrop") ?: cover,
            volumeName = volume,
        ).also { Log.d(TAG, "ISO $base -> $type") }
    }

    /** "Season 1/Disc1.iso" -> "Season 1 Disc1"; "BRAVE.iso" -> "Brave". */
    private fun isoTitle(iso: File): String {
        val base = iso.nameWithoutExtension
        val generic = Regex("(?i)(disc|disk|d|dvd|bd)[ _-]?\\d+|video_ts|image|movie")
        return if (generic.matches(base) && iso.parentFile != null) prettify(iso.parentFile!!.name) + " " + prettify(base)
        else prettify(base)
    }

    /** Names of the entries in an ISO9660 image's root directory. */
    private fun iso9660RootNames(iso: File): Set<String>? =
        Iso9660(iso).use { if (it.isValid) it.list().map { e -> e.name }.toSet() else null }

    /**
     * Frame rate per libVLC DVD title (0 = menus): 25 fps for PAL, 29.97 for NTSC, read from the
     * video attributes of each title's title set. libVLC often reports a DVD's frame rate late or
     * not at all, and refresh-rate matching needs it. Menus can differ from the film, so this goes
     * through the title table (TT_SRPT) instead of trusting VIDEO_TS.IFO alone.
     */
    fun dvdFrameRates(path: String): Map<Int, Float> = try { readDvdFrameRates(File(path)) }
        catch (t: Throwable) { Log.w(TAG, "Can't read DVD video attributes for $path", t); emptyMap() }

    private fun readDvdFrameRates(f: File): Map<Int, Float> {
        val iso = if (f.isFile) Iso9660(f) else null
        try {
            fun ifo(name: String, max: Int): ByteArray? =
                if (iso != null) iso.readFile("VIDEO_TS/$name", max)
                else child(f, "VIDEO_TS")?.let { child(it, name) }?.inputStream()?.use { s ->
                    val b = ByteArray(max); var n = 0
                    while (n < max) { val r = s.read(b, n, max - n); if (r < 0) break; n += r }
                    b.copyOf(n)
                }
            fun rate(attr: Int) = when ((attr shr 4) and 3) { 0 -> 30000f / 1001f; 1 -> 25f; else -> null }
            fun be32(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
                ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

            val vmg = ifo("VIDEO_TS.IFO", 256 * 1024)
            if (vmg == null || vmg.size < 0x102 || String(vmg, 0, 12, Charsets.US_ASCII) != "DVDVIDEO-VMG") return emptyMap()
            val out = mutableMapOf<Int, Float>()
            rate(vmg[0x100].toInt())?.let { out[0] = it }
            val tt = be32(vmg, 0xC4) * 2048
            if (tt > 0 && tt + 8 <= vmg.size) {
                val count = ((vmg[tt].toInt() and 0xFF) shl 8) or (vmg[tt + 1].toInt() and 0xFF)
                val vtsRates = mutableMapOf<Int, Float?>()
                for (i in 0 until count) {
                    val e = tt + 8 + i * 12
                    if (e + 12 > vmg.size) break
                    val vtsn = vmg[e + 6].toInt() and 0xFF
                    val r = vtsRates.getOrPut(vtsn) {
                        ifo("VTS_%02d_0.IFO".format(vtsn), 0x202)?.takeIf { it.size >= 0x202 }?.let { rate(it[0x200].toInt()) }
                    }
                    if (r != null) out[i + 1] = r
                }
            }
            return out
        } finally { iso?.close() }
    }

    /** Kodi-style artwork next to an image: Brave.jpg, Brave-poster.jpg, Brave-fanart.jpg. */
    private fun siblingImage(iso: File, vararg suffixes: String): String? {
        val base = iso.nameWithoutExtension.lowercase()
        val files = iso.parentFile?.listFiles() ?: return null
        for (s in suffixes) for (ext in listOf("jpg", "jpeg", "png", "webp")) {
            files.firstOrNull { it.name.lowercase() == "$base$s.$ext" }?.let { return it.absolutePath }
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
        val s = raw.replace('_', ' ').replace('.', ' ')
            .replace(Regex("(?<=[a-z])(?=[A-Z0-9])"), " ")   // "SexAndTheCityS1" -> "Sex And The City S1"
            .trim().replace(Regex("\\s+"), " ")
        if (s.any { it.isLowerCase() } && s.any { it.isUpperCase() }) return s   // already mixed case
        return s.lowercase().split(' ').joinToString(" ") { w ->
            if (w.length <= 3 && w.all { it.isLetter() } && w in setOf("ii", "iii", "iv", "vi", "vii")) w.uppercase()
            else w.replaceFirstChar { it.titlecase() }
        }
    }
}
