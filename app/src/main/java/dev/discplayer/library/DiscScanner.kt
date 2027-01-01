package dev.discplayer.library

import android.content.Context
import android.os.storage.StorageManager
import android.util.Log
import java.io.File
import java.text.Normalizer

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

    /** Artwork extracted from disc images (BDMV/META inside an .iso can't be shown in place). */
    private var artDir: File? = null

    fun scanAll(context: Context): List<Disc> {
        artDir = File(context.filesDir, "art").apply { mkdirs() }
        val discs = mutableListOf<Disc>()
        for ((name, root) in volumes(context)) {
            val before = discs.size
            walk(root, 0, name, discs)
            Log.i(TAG, "Volume $name ($root): ${discs.size - before} discs")
        }
        return discs.sortedWith { a, b -> naturalCompare(sortTitle(a.title), sortTitle(b.title)) }
    }

    private fun walk(dir: File, depth: Int, volume: String, out: MutableList<Disc>) {
        identify(dir, volume)?.let { out += it; return }
        if (depth >= MAX_DEPTH) return
        val children = dir.listFiles() ?: return
        for (c in children) {
            if (c.name.startsWith(".") || c.name.startsWith("$")) continue   // also skips macOS "._" sidecars
            if (c.isFile) {
                if (c.name.endsWith(".iso", true)) identify(c, volume)?.let { out += it }
                continue
            }
            if (c.name.equals("System Volume Information", true) || c.name.equals("LOST.DIR", true)) continue
            walk(c, depth + 1, volume, out)
        }
    }

    /**
     * Returns a Disc if [target] is the root folder of a disc backup or a disc image (.iso).
     * Both are judged by the disc's own structure: BDMV/index.bdmv (its version tells UHD from
     * Blu-ray, BDMV/JAR or BDMV/BDJO mean Java menus) or VIDEO_TS/VIDEO_TS.IFO.
     */
    fun identify(target: File, volume: String = ""): Disc? = try {
        DiscFs.open(target)?.use { fs -> identify(fs, target, volume) }
    } catch (t: Throwable) {
        Log.w(TAG, "Can't read $target", t)
        null
    }

    private fun identify(fs: DiscFs, target: File, volume: String): Disc? {
        val isImage = target.isFile
        val userCover = if (isImage) siblingImage(target, "", "-poster", "-cover") ?: userImage(target.parentFile, "poster", "cover", "folder")
            else userImage(target, "poster", "cover", "folder")
        val userBackdrop = if (isImage) siblingImage(target, "-fanart", "-backdrop") else userImage(target, "fanart", "backdrop", "background")
        val name = seasonDisc(discName(target))

        val index = fs.read("BDMV/index.bdmv", 8)
        if (index != null) {
            // "INDX" + version: 0100/0200 = Blu-ray, 0300 = UHD Blu-ray.
            val version = if (index.size == 8 && String(index, 0, 4, Charsets.US_ASCII) == "INDX") String(index, 4, 4, Charsets.US_ASCII) else null
            val hasJava = fs.list("BDMV/JAR")?.isNotEmpty() == true || fs.list("BDMV/BDJO")?.isNotEmpty() == true
            val metaTitle = readBdmtTitle(fs)
            val cover = userCover ?: metaImage(fs, target)
            return Disc(
                path = target.absolutePath,
                title = seasonDisc(metaTitle?.let { if (it.any(Char::isLowerCase)) it else prettify(it) } ?: name),
                type = if (version == "0300") DiscType.UHD else DiscType.BLURAY,
                hasJavaMenus = hasJava,
                coverPath = cover,
                backdropPath = userBackdrop ?: cover,
                volumeName = volume,
            ).also { if (isImage) Log.d(TAG, "Image ${target.name} -> ${it.type} java=$hasJava") }
        }
        if (fs.exists("VIDEO_TS/VIDEO_TS.IFO")) {
            return Disc(
                path = target.absolutePath,
                title = name,
                type = DiscType.DVD,
                hasJavaMenus = false,
                coverPath = userCover,
                backdropPath = userBackdrop ?: userCover,
                volumeName = volume,
            ).also { if (isImage) Log.d(TAG, "Image ${target.name} -> DVD") }
        }
        if (isImage) Log.i(TAG, "Not a disc image: $target (root=${fs.list("")?.map { it.name }})")
        else if (mkvFiles(target).isNotEmpty()) {
            return Disc(
                path = target.absolutePath,
                title = name,
                type = DiscType.MKV,
                hasJavaMenus = false,
                coverPath = userCover,
                backdropPath = userBackdrop ?: userCover,
                volumeName = volume,
            )
        }
        return null
    }

    /** MakeMKV names its files <name>_tNN.mkv; requiring that keeps a folder of loose films from becoming one "disc". */
    private val makeMkvFile = Regex("(?i).+_t\\d{2,3}\\.mkv")

    /** The video files of a MakeMKV ("MKV" mode) folder, in title order. */
    fun mkvFiles(dir: File): List<File> =
        dir.listFiles { f -> f.isFile && !f.name.startsWith(".") && makeMkvFile.matches(f.name) }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()

    /** "SexAndTheCityS2/Disc1(.iso)" -> "Sex And The City S2 Disc 1"; "BRAVE.iso" -> "Brave". */
    private fun discName(target: File): String {
        val base = if (target.isFile) target.nameWithoutExtension else target.name
        val generic = Regex("(?i)(disc|disk|d|dvd|bd)[ _-]?\\d+|video_ts|image|movie")
        return if (generic.matches(base) && target.parentFile != null) prettify(target.parentFile!!.name) + " " + prettify(base)
        else prettify(base)
    }

    /**
     * Frame rate per libVLC DVD title (0 = menus): 25 fps for PAL, 29.97 for NTSC, read from the
     * video attributes of each title's title set. libVLC often reports a DVD's frame rate late or
     * not at all, and refresh-rate matching needs it. Menus can differ from the film, so this goes
     * through the title table (TT_SRPT) instead of trusting VIDEO_TS.IFO alone.
     */
    fun dvdFrameRates(path: String): Map<Int, Float> = try {
        DiscFs.open(File(path))?.use { readDvdFrameRates(it) } ?: emptyMap()
    } catch (t: Throwable) { Log.w(TAG, "Can't read DVD video attributes for $path", t); emptyMap() }

    private fun readDvdFrameRates(fs: DiscFs): Map<Int, Float> {
        fun rate(attr: Int) = when ((attr shr 4) and 3) { 0 -> 30000f / 1001f; 1 -> 25f; else -> null }
        val vmg = fs.read("VIDEO_TS/VIDEO_TS.IFO", 256 * 1024)
        if (vmg == null || vmg.size < 0x102 || String(vmg, 0, 12, Charsets.US_ASCII) != "DVDVIDEO-VMG") return emptyMap()
        val out = mutableMapOf<Int, Float>()
        rate(vmg[0x100].toInt())?.let { out[0] = it }
        val tt = be32(vmg, 0xC4) * 2048
        if (tt > 0 && tt + 8 <= vmg.size) {
            val vtsRates = mutableMapOf<Int, Float?>()
            for (i in 0 until be16(vmg, tt)) {
                val e = tt + 8 + i * 12
                if (e + 12 > vmg.size) break
                val vtsn = vmg[e + 6].toInt() and 0xFF
                val r = vtsRates.getOrPut(vtsn) {
                    fs.read("VIDEO_TS/VTS_%02d_0.IFO".format(vtsn), 0x202)?.takeIf { it.size >= 0x202 }?.let { rate(it[0x200].toInt()) }
                }
                if (r != null) out[i + 1] = r
            }
        }
        return out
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

    /** Many Blu-rays carry a disc title in BDMV/META/DL/bdmt_<lang>.xml. */
    private fun readBdmtTitle(fs: DiscFs): String? {
        val files = fs.list("BDMV/META/DL")?.filter { it.name.startsWith("bdmt_", true) && it.name.endsWith(".xml", true) } ?: return null
        for (f in files.sortedBy { if (it.name.contains("eng", true)) 0 else 1 }) {
            try {
                val text = String(fs.read("BDMV/META/DL/${f.name}", 64 * 1024) ?: continue, Charsets.UTF_8)
                val m = Regex("<di:name>\\s*(.*?)\\s*</di:name>", RegexOption.DOT_MATCHES_ALL).find(text)
                val name = m?.groupValues?.get(1)?.trim()
                if (!name.isNullOrBlank()) return unescapeXml(name)
            } catch (_: Throwable) {}
        }
        return null
    }

    /** The largest image in BDMV/META/DL (the disc's own artwork). Copied out of images so it can be shown. */
    private fun metaImage(fs: DiscFs, target: File): String? {
        val best = fs.list("BDMV/META/DL")
            ?.filter { !it.name.startsWith(".") && (it.name.endsWith(".jpg", true) || it.name.endsWith(".png", true)) }
            ?.maxByOrNull { it.size } ?: return null
        val path = "BDMV/META/DL/${best.name}"
        if (fs is FolderFs) return fs.file(path)?.absolutePath
        val dir = artDir ?: return null
        val out = File(dir, "%08x-%s".format(target.absolutePath.hashCode(), best.name))
        if (!out.exists() || out.length() != best.size) {
            val bytes = fs.read(path, 8 shl 20) ?: return null
            out.writeBytes(bytes)
        }
        return out.absolutePath
    }

    private fun userImage(dir: File?, vararg bases: String): String? {
        val files = dir?.listFiles() ?: return null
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

    /**
     * One spelling for TV disc names, so a series lists consistently whatever each disc calls
     * itself: "The Big Bang Theory S4 D1" and "Sex And The City S2 Disc 1" become
     * "... Season 4 Disc 1" / "... Season 2 Disc 1", like "... Season 1 Disc 1".
     */
    fun seasonDisc(title: String): String =
        title.replace(Regex("(?i)\\bS(?:eason)?\\s*(\\d+)\\s*(?:D|Disc|Disk)\\s*(\\d+)\\b"), "Season $1 Disc $2")

    /** Case-insensitive, with numbers compared by value: "Season 2" before "Season 10". */
    fun naturalCompare(a: String, b: String): Int {
        val chunk = Regex("\\d+|\\D+")
        val x = chunk.findAll(a.lowercase()).map { it.value }.toList()
        val y = chunk.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val c = if (x[i][0].isDigit() && y[i][0].isDigit())
                compareValues(x[i].trimStart('0').length, y[i].trimStart('0').length).takeIf { it != 0 }
                    ?: x[i].trimStart('0').compareTo(y[i].trimStart('0'))
            else x[i].compareTo(y[i])
            if (c != 0) return c
        }
        return x.size - y.size
    }

    /** The title without a leading "The", for sorting and filing: "The Matrix" -> "Matrix", "Thelma" and "The" stay. */
    fun sortTitle(title: String): String = title.trim().replace(Regex("^the\\s+", RegexOption.IGNORE_CASE), "")

    /** The letter a title is filed under: "Élite" -> 'E', "The Matrix" -> 'M', "300" or "(500) Days" -> '#'. */
    fun indexLetter(title: String): Char {
        val first = Normalizer.normalize(sortTitle(title), Normalizer.Form.NFD).firstOrNull() ?: return '#'
        return if (first.isLetter()) first.uppercaseChar() else '#'
    }

    /** Groups discs by [indexLetter], '#' first and then alphabetically; the order within a letter is kept. */
    fun byLetter(discs: List<Disc>): Map<Char, List<Disc>> = discs.groupBy { indexLetter(it.title) }.toSortedMap()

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
