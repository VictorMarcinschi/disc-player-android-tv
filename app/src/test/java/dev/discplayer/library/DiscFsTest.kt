package dev.discplayer.library

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Reads real disc backups (folders or .iso images) through DiscFs. Disc images are too big
 * to keep in the repo, so this runs only when they're named on the command line:
 *   BDP_TEST_DISCS="/Volumes/MOVIES/Movies/TANGLED.iso:/path/BD.iso" ./gradlew testDebugUnitTest
 */
class DiscFsTest {
    @Test
    fun readsDiscStructure() {
        val paths = System.getenv("BDP_TEST_DISCS")?.split(':')?.filter { it.isNotBlank() }.orEmpty()
        assumeTrue("BDP_TEST_DISCS not set", paths.isNotEmpty())
        for (p in paths) {
            val fs = DiscFs.open(File(p))
            assertNotNull("can't open $p", fs)
            fs!!.use {
                val root = fs.list("")?.map { it.name }
                println("$p [${fs.javaClass.simpleName}] root=$root")
                val index = fs.read("BDMV/index.bdmv", 8)
                if (index != null) {
                    println("  index.bdmv ${String(index, Charsets.US_ASCII)}  JAR=${fs.list("BDMV/JAR")?.size}  " +
                        "META/DL=${fs.list("BDMV/META/DL")?.map { "${it.name}:${it.size}" }}  PLAYLIST=${fs.list("BDMV/PLAYLIST")?.size}")
                    assertTrue(String(index, 0, 4, Charsets.US_ASCII) == "INDX")
                    val longest = Mpls.durations(fs).maxByOrNull { it.value }?.key
                    if (longest != null) println("  playlist $longest audio: ${Mpls.audioStreams(fs, longest)}")
                } else {
                    val ifo = fs.read("VIDEO_TS/VIDEO_TS.IFO", 12)
                    println("  VIDEO_TS=${fs.list("VIDEO_TS")?.size} files, IFO=${ifo?.let { String(it, Charsets.US_ASCII) }}")
                    assertTrue("no BDMV or VIDEO_TS in $p", ifo != null && String(ifo, Charsets.US_ASCII) == "DVDVIDEO-VMG")
                }
            }
        }
    }
}
