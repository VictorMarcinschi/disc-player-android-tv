package dev.discplayer.player

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.discplayer.BuildConfig
import dev.discplayer.R
import dev.discplayer.databinding.ActivityPlayerBinding
import dev.discplayer.databinding.ItemPanelBinding
import dev.discplayer.library.Disc
import dev.discplayer.library.DiscFs
import dev.discplayer.library.DiscScanner
import dev.discplayer.library.Mpls
import dev.discplayer.library.DiscType
import dev.discplayer.library.ResumePoint
import dev.discplayer.library.Store
import dev.discplayer.ui.dp
import dev.discplayer.ui.MainActivity
import dev.discplayer.ui.formatTime
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import java.io.File
import kotlin.math.abs
import java.text.DateFormat
import java.util.Date

private const val TAG = "BDP.Player"

class PlayerActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_MODE = "mode"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TIME = "time"
        /** libVLC title indices of a TV disc's episodes: when one ends, the next one starts. */
        const val EXTRA_EPISODES = "episodes"
        /** Position in [EXTRA_EPISODES] to start at. */
        const val EXTRA_EPISODE = "episode"
        const val MODE_MENUS = "menus"
        const val MODE_FEATURE = "feature"
        // libvlc_navigate_popup in the C API; the Java binding has no constant for it.
        private const val NAVIGATE_POPUP = 5
        private const val OSD_TIMEOUT = 5000L
    }

    private lateinit var b: ActivityPlayerBinding
    private lateinit var store: Store
    private lateinit var disc: Disc
    private lateinit var libVLC: LibVLC
    private lateinit var mp: MediaPlayer
    private lateinit var displayMatcher: DisplayModeMatcher

    private var withMenus = true
    private var resumeTitle = -1
    private var resumeMs = 0L
    private var startupDone = false      // initial title selection / resume applied
    private var popupMode = false        // user opened a Blu-ray pop-up menu
    private var lastMenuState = false
    private var lastSave = 0L
    private var pendingSeek: Long? = null
    private var seekStep = 10_000L
    private var lastTitle = -2
    private var matchedFps = 0f
    private var episodes = IntArray(0)
    private var episodePos = 0
    private var titleSwitchAt = 0L       // when we last changed title ourselves (libVLC reports the old one briefly)
    private var lastPlayTimeMs = 0L      // where the current (non-menu) title was at the last tick,
    private var lastPlayLengthMs = 0L    // to tell a normal ending from a damaged disc
    private var errorShown = false
    private var files: List<File> = emptyList()   // a MakeMKV folder: one file per title
    private var fileIndex = 0

    private val handler = Handler(Looper.getMainLooper())
    private val hideOsd = Runnable { setOsdVisible(false) }
    private val hideFlash = Runnable { b.flash.visibility = View.GONE }
    private val commitSeek = Runnable { pendingSeek?.let { seekTo(it) }; pendingSeek = null; b.seek.pendingMs = null }
    private val ticker = object : Runnable {
        override fun run() { tick(); handler.postDelayed(this, 500) }
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(b.root)
        store = Store(this)
        displayMatcher = DisplayModeMatcher(this)

        val path = intent.getStringExtra(EXTRA_PATH) ?: return finish()
        disc = store.cachedLibrary().firstOrNull { it.path == path } ?: DiscScanner.identify(File(path)) ?: return finish()
        withMenus = intent.getStringExtra(EXTRA_MODE) != MODE_FEATURE && disc.supportsMenus
        resumeTitle = intent.getIntExtra(EXTRA_TITLE, -1)
        resumeMs = intent.getLongExtra(EXTRA_TIME, 0)
        if (disc.type == DiscType.MKV) {
            files = DiscScanner.mkvFiles(File(disc.path))
            if (files.isEmpty()) return finish()
        }
        episodes = intent.getIntArrayExtra(EXTRA_EPISODES) ?: IntArray(0)
        episodePos = intent.getIntExtra(EXTRA_EPISODE, 0).coerceIn(0, maxOf(episodes.size - 1, 0))
        if (episodes.isNotEmpty() && resumeTitle < 0) resumeTitle = episodes[episodePos]
        if (files.isNotEmpty() && resumeTitle < 0) {
            // Main video of a video-file folder: the longest file (lengths come from the disc page's probe).
            resumeTitle = store.titles(disc)?.maxByOrNull { it.durationMs }?.index ?: 0
        }

        val options = arrayListOf(
            if (store.verboseLogging || BuildConfig.DEBUG) "-vv" else "-v",
            "--audio-time-stretch",
            if (store.audioPassthrough) "--spdif" else "--no-spdif",
            "--deinterlace=-1",
            "--deinterlace-mode=blend",
            // Disc subtitles (DVD, PGS) are bitmaps; the text renderer is only for text subtitles and
            // its font scan took 36 s before the first frame on the Bravia.
            "--text-renderer=none",
        )
        Log.i(TAG, "Opening ${disc.mrl} menus=$withMenus resume=$resumeTitle@$resumeMs episodes=${episodes.toList()} options=$options")
        libVLC = LibVLC(this, options)
        mp = MediaPlayer(libVLC)
        mp.attachViews(b.video, null, true, false)
        mp.setEventListener(::onEvent)

        b.osdTitle.text = disc.title
        buildButtons()
        b.panelList.layoutManager = LinearLayoutManager(this)
        b.panelList.itemAnimator = null
        start()
    }

    private fun start() {
        // Without menus we jump straight to the main video's title once titles are known.
        val media = if (files.isNotEmpty()) {
            fileIndex = resumeTitle.coerceIn(0, files.size - 1)
            Log.i(TAG, "File ${files[fileIndex].name}")
            Media(libVLC, files[fileIndex].absolutePath)
        } else Media(libVLC, Uri.parse(disc.mrl))
        // DVDs decode in software: on the Bravia, MediaCodec drops the single still frame a DVD menu
        // is made of (the new menu's buttons appear over the old picture). 720x576 MPEG-2 is cheap,
        // and software frames also get libVLC's deinterlacing. Blu-ray and files stay hardware.
        media.setHWDecoderEnabled(disc.type != DiscType.DVD, false)
        if (disc.isBluRay) media.addOption(if (withMenus) ":bluray-menu" else ":no-bluray-menu")
        mp.setMedia(media)
        media.release()
        b.spinner.visibility = View.VISIBLE
        mp.play()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onStop() {
        super.onStop()
        saveResume(force = true)
        // Leaving the activity (Home button, input switch): stop playback cleanly.
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::mp.isInitialized) {
            mp.setEventListener(null)
            mp.stop()
            mp.detachViews()
            mp.release()
            libVLC.release()
        }
        if (::displayMatcher.isInitialized) displayMatcher.restore()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ libVLC events

    private fun onEvent(e: MediaPlayer.Event) {
        when (e.type) {
            MediaPlayer.Event.Opening -> Log.i(TAG, "Opening")
            MediaPlayer.Event.Buffering -> b.spinner.visibility = if (e.buffering < 100f) View.VISIBLE else View.GONE
            MediaPlayer.Event.Playing -> {
                Log.i(TAG, "Playing")
                b.spinner.visibility = View.GONE
                applyStartup()
            }
            MediaPlayer.Event.Vout -> {
                Log.i(TAG, "Vout count=${e.voutCount} track=${describeVideo()}")
                b.spinner.visibility = View.GONE
                applyStartup()
                matchRefreshRate()
            }
            MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESSelected -> {
                applyStartup()
                matchRefreshRate()
            }
            MediaPlayer.Event.LengthChanged -> b.seek.lengthMs = e.lengthChanged
            MediaPlayer.Event.EndReached -> onEnded()
            MediaPlayer.Event.EncounteredError -> {
                Log.e(TAG, "EncounteredError for ${disc.mrl}")
                showError()
            }
        }
    }

    /** Once titles are known: resume position (or episode), or pick the main video when menus are off. */
    private fun applyStartup() {
        if (startupDone) return
        val titles = titleList() ?: return
        if (titles.isEmpty()) return
        // Titles can be listed before their lengths are known; picking the "longest" then would pick title 0.
        if (resumeTitle < 0 && !withMenus && titles.none { it.duration > 0 }) return
        startupDone = true
        Log.i(TAG, "Titles: " + titles.mapIndexed { i, t -> "$i:${t.name ?: "-"}:${formatTime(t.duration)}${if (t.isMenu()) ":MENU" else ""}" }.joinToString())
        if (resumeTitle >= 0 && resumeTitle < titles.size) {
            if (currentTitle() != resumeTitle) selectTitle(resumeTitle)
            titleSwitchAt = System.currentTimeMillis()
            if (resumeMs > 0) {
                handler.postDelayed({ mp.setTime(resumeMs) }, 400)
                flash("Resuming at ${formatTime(resumeMs)}")
            } else if (episodes.size > 1) {
                flash("Episode ${episodePos + 1} of ${episodes.size}")
            }
            return
        }
        if (!withMenus) {
            val main = titles.withIndex().filter { !it.value.isMenu() }.maxByOrNull { it.value.duration }?.index ?: return
            if (currentTitle() != main) {
                Log.i(TAG, "Selecting main video title $main")
                selectTitle(main)
            }
        }
    }

    /** DVDs: libVLC reports the frame rate late or not at all, so it also comes from the disc's IFOs. */
    private val dvdFps: Map<Int, Float> by lazy {
        if (disc.type == DiscType.DVD) DiscScanner.dvdFrameRates(disc.path).also { Log.i(TAG, "DVD frame rates by title: $it") } else emptyMap()
    }

    private fun videoFps(): Float? {
        val vt = currentVideoTrack()
        if (vt != null && vt.frameRateDen > 0 && vt.frameRateNum > 0) return vt.frameRateNum.toFloat() / vt.frameRateDen
        return dvdFps[currentTitle()]
    }

    private fun matchRefreshRate() {
        // Never for menus: a DVD's menus can be NTSC while the episodes are PAL, and every switch blanks the TV.
        if (!store.matchFrameRate || inDiscMenu() || isMenuTitle(currentTitle())) return
        val fps = videoFps() ?: return
        if (fps == matchedFps) return
        matchedFps = fps
        displayMatcher.match(fps)
    }

    /**
     * libVLC's Java Media caches its track list the first time it's read, which is usually
     * before the decoder knows the size and frame rate (it stays "0x0"). Clearing the cache
     * makes it ask the native side again.
     */
    private fun currentVideoTrack(): IMedia.VideoTrack? {
        refreshMediaTracks()
        return mp.getCurrentVideoTrack()
    }

    /** The media's elementary streams (codec, channels, ...), freshly read. */
    private fun mediaTracks(): List<IMedia.Track> {
        val media = mp.media ?: return emptyList()   // getMedia() adds a reference
        return try {
            runCatching { mediaTracksField?.set(media, null) }
            (0 until media.trackCount).mapNotNull { media.getTrack(it) }
        } finally { media.release() }
    }

    private fun refreshMediaTracks() {
        val media = mp.media ?: return
        try { runCatching { mediaTracksField?.set(media, null) } } finally { media.release() }
    }

    private val mediaTracksField by lazy {
        runCatching { Media::class.java.getDeclaredField("mNativeTracks").apply { isAccessible = true } }
            .onFailure { Log.w(TAG, "Can't refresh libVLC track info", it) }.getOrNull()
    }

    private fun describeVideo(): String {
        val vt = currentVideoTrack() ?: return "no video"
        val fps = videoFps()?.let { "%.3f".format(it) } ?: "?"
        val size = if (vt.width > 0) " ${vt.width}x${vt.height}" else ""
        return "${vt.codec}$size ${fps}fps"
    }

    // ------------------------------------------------------------------ titles

    /** A title as the player sees it: one of the disc's titles, or one file of a video-file folder. */
    private class TitleInfo(val duration: Long, private val menu: Boolean, val name: String?) {
        fun isMenu() = menu
    }

    private fun titleList(): List<TitleInfo>? {
        if (files.isEmpty()) return mp.getTitles()?.map { TitleInfo(it.duration, it.isMenu(), it.name) }
        val known = fileTitles
        return files.mapIndexed { i, f ->
            TitleInfo(known.firstOrNull { it.index == i }?.durationMs ?: 0, false, f.nameWithoutExtension)
        }
    }

    private val fileTitles by lazy { store.titles(disc).orEmpty() }

    private fun currentTitle(): Int = if (files.isNotEmpty()) fileIndex else mp.getTitle()

    /** A disc changes title in place; a video-file folder opens the other file. */
    private fun selectTitle(i: Int) {
        if (files.isEmpty()) { mp.setTitle(i); return }
        if (i == fileIndex && startupDone) return
        resumeTitle = i
        resumeMs = 0
        startupDone = false
        start()
    }

    // ------------------------------------------------------------------ endings and errors

    /**
     * libVLC also reports "end reached" when a damaged or incomplete disc can't be read any
     * further, so only an ending close to the end of the title counts as the video finishing.
     */
    private fun onEnded() {
        if (errorShown) return
        val nearEnd = lastPlayLengthMs > 0 && lastPlayLengthMs - lastPlayTimeMs < maxOf(90_000L, lastPlayLengthMs / 20)
        Log.i(TAG, "EndReached at ${formatTime(lastPlayTimeMs)} of ${formatTime(lastPlayLengthMs)} nearEnd=$nearEnd")
        if (!nearEnd) { showError(); return }
        if (episodes.isNotEmpty() && nextEpisode(restart = true)) return
        store.clearResume(disc)
        finish()
    }

    /** Goes on to the next episode; false after the last one. [restart] after libVLC has stopped (Blu-ray). */
    private fun nextEpisode(restart: Boolean): Boolean {
        if (episodePos + 1 >= episodes.size) return false
        episodePos++
        val title = episodes[episodePos]
        Log.i(TAG, "Next episode ${episodePos + 1}/${episodes.size} -> title $title")
        // Remember the new episode right away, so leaving in its first minute still resumes here.
        store.saveResume(disc, ResumePoint(title, 0, 0, false, System.currentTimeMillis()))
        lastPlayTimeMs = 0; lastPlayLengthMs = 0
        titleSwitchAt = System.currentTimeMillis()
        if (restart) {
            resumeTitle = title
            resumeMs = 0
            startupDone = false
            start()
        } else {
            selectTitle(title)
            flash("Episode ${episodePos + 1} of ${episodes.size}")
        }
        return true
    }

    private fun showError() {
        if (errorShown || isFinishing) return
        errorShown = true
        handler.removeCallbacks(ticker)
        b.spinner.visibility = View.GONE
        b.menuHint.visibility = View.GONE
        setOsdVisible(false)
        mp.stop()
        AlertDialog.Builder(this)
            .setTitle("Can't play this disc")
            .setMessage("The video on this disc is damaged or incomplete, so it can't be played.")
            .setPositiveButton("Back to library") { _, _ -> backToLibrary() }
            .setOnCancelListener { backToLibrary() }
            .create()
            .apply {
                // Focus the button, so the first OK on the remote acts on it.
                setOnShowListener { getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus() }
                show()
            }
    }

    private fun backToLibrary() {
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    // ------------------------------------------------------------------ periodic UI update

    private fun inDiscMenu(): Boolean {
        if (!withMenus) return false
        if (popupMode) return true
        val titles = titleList() ?: return false
        val cur = currentTitle()
        return cur in titles.indices && titles[cur].isMenu()
    }

    private fun isMenuTitle(t: Int): Boolean = titleList()?.getOrNull(t)?.isMenu() == true

    private fun tick() {
        val menu = inDiscMenu()
        if (menu != lastMenuState) {
            lastMenuState = menu
            Log.i(TAG, "Disc menu mode: $menu (title=${currentTitle()}, popup=$popupMode)")
            if (menu) setOsdVisible(false)
        }
        b.menuHint.visibility = if (menu && b.panel.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        b.menuHint.text = if (popupMode) "Pop-up menu  ·  ◀ ▲ ▼ ▶ navigate  ·  OK select  ·  BACK close"
            else "Disc menu  ·  ◀ ▲ ▼ ▶ navigate  ·  OK select"

        val t = currentTitle()
        val len = mp.getLength()
        if (t != lastTitle) { lastPlayTimeMs = 0; lastPlayLengthMs = 0 }
        if (t >= 0 && !isMenuTitle(t) && len > 0) { lastPlayTimeMs = mp.getTime(); lastPlayLengthMs = len }
        if (episodes.isNotEmpty() && startupDone && t >= 0 && t != episodes[episodePos] &&
            System.currentTimeMillis() - titleSwitchAt > 3000) {
            // The disc moved on from the episode (DVDs go to their menu or the next title by themselves).
            val i = episodes.indexOf(t)
            if (i >= 0) {
                Log.i(TAG, "Disc went on to episode ${i + 1} (title $t)")
                episodePos = i
            } else if (!nextEpisode(restart = false)) {
                Log.i(TAG, "Last episode done")
                store.clearResume(disc)
                finish()
                return
            }
        }
        if (!withMenus && startupDone && disc.type == DiscType.DVD && isMenuTitle(t) && episodes.isEmpty()) {
            // The disc's own program went back to its menu (after the credits): treat it as the end.
            Log.i(TAG, "DVD returned to its menu with menus off -> finishing")
            store.clearResume(disc)
            finish()
            return
        }
        if (t != lastTitle) {
            lastTitle = t
            b.seek.chapterOffsets = emptyList()
            matchRefreshRate()
        }
        // Chapters can arrive after the title starts (e.g. resuming a file), so keep asking until there are some.
        if (b.seek.chapterOffsets.isEmpty()) {
            mp.getChapters(-1)?.takeIf { it.isNotEmpty() }?.let { c -> b.seek.chapterOffsets = c.map { it.timeOffset } }
        }
        if (!startupDone) applyStartup()
        if (matchedFps == 0f) matchRefreshRate()   // the frame rate is often only known a moment after Vout
        if (b.osd.visibility == View.VISIBLE) updateOsd()
        saveResume()
    }

    private fun updateOsd() {
        val len = mp.getLength()
        val time = mp.getTime()
        b.seek.lengthMs = len
        b.seek.timeMs = time
        b.timeCurrent.text = formatTime(pendingSeek ?: time)
        b.timeTotal.text = if (len > 0) "-" + formatTime(len - (pendingSeek ?: time)) else ""
        b.clock.text = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
        val titles = titleList()
        val t = currentTitle()
        val chapters = mp.getChapters(-1)
        val parts = mutableListOf<String>()
        if (episodes.isNotEmpty()) parts += "Episode ${episodePos + 1} of ${episodes.size}"
        else if (titles != null && titles.size > 1 && t >= 0) parts += "Title ${t + 1} of ${titles.size}"
        if (chapters != null && chapters.size > 1) parts += "Chapter ${mp.getChapter() + 1} of ${chapters.size}"
        if (len > 0) parts += "Ends at " + DateFormat.getTimeInstance(DateFormat.SHORT)
            .format(Date(System.currentTimeMillis() + (len - time)))
        b.osdPosition.text = parts.joinToString("   ·   ")
        b.osdTech.text = listOf(describeVideo(), "out ${displayMatcher.describeCurrent()}",
            if (withMenus) "menus on" else "menus off").joinToString("   ")
        playPauseButton?.text = if (mp.isPlaying()) "Pause" else "Play"
    }

    private fun saveResume(force: Boolean = false) {
        if (!::mp.isInitialized || !startupDone || errorShown) return
        val now = System.currentTimeMillis()
        if (!force && now - lastSave < 10_000) return
        lastSave = now
        if (inDiscMenu()) return
        val len = mp.getLength()
        val time = mp.getTime()
        if (len < 8 * 60_000 || time < 60_000) return    // not trailers or extras, and not the first minute
        if (time > len * 0.95) { store.clearResume(disc); return }
        store.saveResume(disc, ResumePoint(currentTitle(), time, len, withMenus, now))
    }

    // ------------------------------------------------------------------ OSD

    private var playPauseButton: TextView? = null

    private fun buildButtons() {
        fun button(label: String, action: () -> Unit): TextView {
            val tv = TextView(this, null, 0, R.style.ActionButton)
            tv.text = label
            tv.setOnClickListener { action(); bumpOsd() }
            b.buttons.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)).apply { marginEnd = dp(12) })
            return tv
        }
        playPauseButton = button("Pause") { togglePause() }
        if (withMenus) button("Disc menu") { openDiscMenu() }
        button("Audio") { showAudio() }
        button("Subtitles") { showSubtitles() }
        button("Chapters") { showChapters() }
        button("Titles") { showTitles() }
        button("Picture") { showPicture() }
    }

    private fun setOsdVisible(visible: Boolean) {
        handler.removeCallbacks(hideOsd)
        if (visible) {
            updateOsd()
            if (b.osd.visibility != View.VISIBLE) {
                b.osd.visibility = View.VISIBLE
                b.osd.alpha = 0f
                b.osd.animate().alpha(1f).setDuration(150).start()
                b.seek.requestFocus()
            }
            handler.postDelayed(hideOsd, OSD_TIMEOUT)
        } else if (b.osd.visibility == View.VISIBLE) {
            b.osd.animate().alpha(0f).setDuration(200).withEndAction { b.osd.visibility = View.GONE }.start()
        }
    }

    private fun bumpOsd() {
        if (b.osd.visibility == View.VISIBLE) {
            handler.removeCallbacks(hideOsd)
            handler.postDelayed(hideOsd, OSD_TIMEOUT)
        }
    }

    private fun flash(text: String) {
        b.flash.text = text
        b.flash.visibility = View.VISIBLE
        handler.removeCallbacks(hideFlash)
        handler.postDelayed(hideFlash, 1200)
    }

    // ------------------------------------------------------------------ actions

    private fun togglePause() {
        if (mp.isPlaying()) { mp.pause(); flash("❚❚  Paused") } else { mp.play(); flash("▶  Play") }
        updateOsd()
    }

    private fun seekBy(deltaMs: Long) {
        val len = mp.getLength()
        if (len <= 0) return
        val base = pendingSeek ?: mp.getTime()
        val target = (base + deltaMs).coerceIn(0, len - 1000)
        pendingSeek = target
        b.seek.pendingMs = target
        flash((if (deltaMs > 0) "▶▶  " else "◀◀  ") + formatTime(target))
        if (b.osd.visibility == View.VISIBLE) updateOsd()
        handler.removeCallbacks(commitSeek)
        handler.postDelayed(commitSeek, 600) // coalesce repeated presses into one seek
    }

    private fun seekTo(ms: Long) {
        Log.i(TAG, "Seek to ${formatTime(ms)}")
        mp.setTime(ms)
    }

    private fun openDiscMenu() {
        setOsdVisible(false)
        val titles = titleList()
        if (disc.type == DiscType.DVD) {
            val menu = titles?.indexOfFirst { it.isMenu() } ?: -1
            Log.i(TAG, "DVD menu -> title $menu")
            if (menu >= 0) selectTitle(menu) else flash("This disc has no menu")
        } else {
            // Blu-ray: the pop-up menu (shown over the film) is what the remote's MENU key does on a real player.
            Log.i(TAG, "BD pop-up menu toggle")
            mp.navigate(NAVIGATE_POPUP)
            popupMode = !popupMode
        }
    }

    private fun goToTopMenu() {
        val menu = titleList()?.indexOfFirst { it.isMenu() } ?: -1
        if (menu >= 0) { popupMode = false; selectTitle(menu) } else flash("No top menu")
    }

    private fun navigate(dir: Int) {
        mp.navigate(dir)
    }

    // ------------------------------------------------------------------ side panel

    private data class Option(val label: String, val sub: String? = null, val selected: Boolean = false, val action: () -> Unit)

    private fun showPanel(title: String, options: List<Option>) {
        if (options.isEmpty()) { flash("Nothing to choose"); return }
        setOsdVisible(false)
        b.panelTitle.text = title
        b.panelList.adapter = PanelAdapter(options)
        // Fade in place rather than slide in: over the video SurfaceView, Android only recounts which
        // parts of the window draw when the layout changes, not when a view moves. A panel that slides
        // in from off screen stays counted as "transparent", and the Bravia's compositor then skips it.
        b.panel.animate().cancel()
        b.panel.translationX = 0f
        b.panel.alpha = 0f
        b.panel.visibility = View.VISIBLE
        b.panel.animate().alpha(1f).setDuration(150).start()
        val sel = options.indexOfFirst { it.selected }.coerceAtLeast(0)
        b.panelList.scrollToPosition(sel)
        b.panelList.post { b.panelList.findViewHolderForAdapterPosition(sel)?.itemView?.requestFocus() }
    }

    private fun hidePanel() {
        b.panel.animate().alpha(0f).setDuration(120).withEndAction { b.panel.visibility = View.GONE }.start()
    }

    private fun showAudio() {
        val cur = mp.getAudioTrack()
        val tracks = mp.getAudioTracks()?.filter { it.id >= 0 } ?: emptyList()
        val streams = mediaTracks().filterIsInstance<IMedia.AudioTrack>()
        // DVDs and files share stream ids with the track list; Blu-ray lists PIDs there, but in the same order.
        val byPosition = streams.none { s -> tracks.any { it.id == s.id } } && streams.size == tracks.size
        val playlist = if (disc.isBluRay) bluRayAudio(currentTitle(), tracks.size) else emptyList()
        showPanel("Audio", tracks.mapIndexed { i, t ->
            val es = if (byPosition) streams[i] else streams.firstOrNull { it.id == t.id }
            val label = if (playlist.size == tracks.size) {
                (audioLabel(t.name, null).first) to listOfNotNull(playlist[i].format, playlist[i].layout).joinToString("  ·  ")
            } else audioLabel(t.name, es)
            Option(label.first, label.second, selected = t.id == cur) { mp.setAudioTrack(t.id); flash("Audio: ${label.first}") }
        })
    }

    private val bluRayAudioCache = mutableMapOf<Int, List<Mpls.Audio>>()

    /**
     * What the playlist behind libVLC title [title] says about its [count] audio streams (Blu-ray
     * only). Playlists of exactly the same length can't be told apart by length (Incredibles 2 has
     * a one-track variant beside the real ones), so when the matched one has a different number of
     * streams, another playlist of the same length with the right number is used.
     */
    private fun bluRayAudio(title: Int, count: Int): List<Mpls.Audio> = bluRayAudioCache.getOrPut(title) {
        val playlist = store.titles(disc)?.firstOrNull { it.index == title }?.playlist ?: -1
        if (playlist < 0) return@getOrPut emptyList()
        runCatching {
            DiscFs.open(File(disc.path))?.use { fs ->
                Mpls.audioStreams(fs, playlist).takeIf { it.size == count } ?: run {
                    val durations = Mpls.durations(fs)
                    val length = durations[playlist] ?: return@run null
                    durations.filter { abs(it.value - length) < 1000 && it.key != playlist }.keys
                        .asSequence().map { Mpls.audioStreams(fs, it) }.firstOrNull { it.size == count }
                }
            }
        }.onFailure { Log.w(TAG, "Can't read playlist $playlist", it) }.getOrNull().orEmpty()
            .also { Log.i(TAG, "Title $title (playlist $playlist) audio: $it") }
    }

    /**
     * "Track 3 - [English]" plus its stream -> ("English", "Dolby TrueHD · 7.1"). libVLC's own
     * names only carry the language, which isn't enough when a disc has five English tracks.
     */
    private fun audioLabel(name: String?, es: IMedia.AudioTrack?): Pair<String, String?> {
        val language = name?.let { Regex("\\[(.+?)]").find(it)?.groupValues?.get(1) }
            ?: es?.language?.takeIf { it.isNotBlank() }
            ?: name ?: "Unknown"
        val details = listOfNotNull(
            es?.description?.takeIf { it.isNotBlank() && it != language },
            es?.let { audioFormat(it) },
            es?.channels?.let { channelLayout(it) },
        ).distinct().joinToString("  ·  ").ifEmpty { null }
        return language to details
    }

    private fun audioFormat(es: IMedia.AudioTrack): String? {
        val c = "${es.codec} ${es.originalCodec}".lowercase()
        return when {
            "truehd" in c || "mlp" in c -> "Dolby TrueHD"
            "eac3" in c || "e-ac3" in c || "a/52 b" in c -> "Dolby Digital Plus"
            "a52" in c || "a/52" in c || "ac3" in c || "ac-3" in c -> "Dolby Digital"
            "dts" in c -> "DTS"
            "lpcm" in c || "pcm" in c -> "PCM"
            "aac" in c || "mp4a" in c -> "AAC"
            "mpeg audio" in c || "mpga" in c || "mp3" in c -> "MPEG audio"
            else -> es.codec?.takeIf { it.isNotBlank() }
        }
    }

    private fun channelLayout(channels: Int): String? = when (channels) {
        0 -> null
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "$channels channels"
    }

    private fun showSubtitles() {
        val cur = mp.getSpuTrack()
        val tracks = mp.getSpuTracks() ?: emptyArray()
        showPanel("Subtitles", tracks.map { t ->
            val name = if (t.id < 0) "Off" else t.name ?: "Track ${t.id}"
            Option(name, selected = t.id == cur) { mp.setSpuTrack(t.id); flash("Subtitles: $name") }
        })
    }

    private fun showChapters() {
        val chapters = mp.getChapters(-1) ?: emptyArray()
        val cur = mp.getChapter()
        showPanel("Chapters", chapters.mapIndexed { i, c ->
            Option(c.name?.takeIf { it.isNotBlank() } ?: "Chapter ${i + 1}", formatTime(c.timeOffset), i == cur) {
                mp.setChapter(i)
            }
        })
    }

    private fun showTitles() {
        val titles = titleList() ?: emptyList()
        val cur = currentTitle()
        val main = titles.withIndex().filter { !it.value.isMenu() }.maxByOrNull { it.value.duration }?.index
        showPanel("Titles", titles.mapIndexed { i, t ->
            val label = when {
                t.isMenu() -> t.name?.takeIf { it.isNotBlank() } ?: "Disc menu"
                else -> t.name?.takeIf { it.isNotBlank() } ?: "Title ${i + 1}"
            }
            val sub = buildString {
                if (t.duration > 0) append(formatTime(t.duration))
                if (i == main) append("   ·   Main video")
                val ep = episodes.indexOf(i)
                if (ep >= 0) append("   ·   Episode ${ep + 1}")
            }.ifEmpty { null }
            Option(label, sub, i == cur) {
                popupMode = false
                // Picking an episode carries on from there; anything else (extras) leaves "play all".
                val ep = episodes.indexOf(i)
                if (ep >= 0) episodePos = ep else episodes = IntArray(0)
                titleSwitchAt = System.currentTimeMillis()
                selectTitle(i)
            }
        } + if (withMenus && disc.type != DiscType.DVD && titles.any { it.isMenu() })
            listOf(Option("Top menu") { goToTopMenu() }) else emptyList())
    }

    private fun showPicture() {
        val cur = mp.getVideoScale()
        val modes = listOf(
            "Fit to screen" to MediaPlayer.ScaleType.SURFACE_BEST_FIT,
            "Fill (crop)" to MediaPlayer.ScaleType.SURFACE_FIT_SCREEN,
            "Stretch" to MediaPlayer.ScaleType.SURFACE_FILL,
            "16:9" to MediaPlayer.ScaleType.SURFACE_16_9,
            "4:3" to MediaPlayer.ScaleType.SURFACE_4_3,
            "Original size" to MediaPlayer.ScaleType.SURFACE_ORIGINAL,
        )
        showPanel("Picture", modes.map { (label, s) -> Option(label, selected = s == cur) { mp.setVideoScale(s); flash(label) } })
    }

    private inner class PanelAdapter(val options: List<Option>) : RecyclerView.Adapter<PanelAdapter.VH>() {
        inner class VH(val pb: ItemPanelBinding) : RecyclerView.ViewHolder(pb.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemPanelBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun getItemCount() = options.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val o = options[position]
            holder.pb.label.text = o.label
            holder.pb.sublabel.text = o.sub
            holder.pb.sublabel.visibility = if (o.sub != null) View.VISIBLE else View.GONE
            holder.pb.check.visibility = if (o.selected) View.VISIBLE else View.INVISIBLE
            holder.pb.root.setOnClickListener { o.action(); hidePanel() }
        }
    }

    // ------------------------------------------------------------------ remote control

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && BuildConfig.DEBUG)
            Log.d(TAG, "key ${KeyEvent.keyCodeToString(event.keyCode)} repeat=${event.repeatCount}")
        if (event.action == KeyEvent.ACTION_DOWN && handleKey(event)) return true
        if (event.action == KeyEvent.ACTION_UP && isConsumedKey(event.keyCode)) return true
        val r = super.dispatchKeyEvent(event)
        bumpOsd()
        return r
    }

    private fun isConsumedKey(code: Int) = code in setOf(
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_GUIDE,
    )

    private fun handleKey(e: KeyEvent): Boolean {
        val code = e.keyCode
        val panelOpen = b.panel.visibility == View.VISIBLE
        val osdOpen = b.osd.visibility == View.VISIBLE
        val menu = inDiscMenu()

        // Keys that work everywhere
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> { togglePause(); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (!mp.isPlaying()) togglePause(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (mp.isPlaying()) togglePause(); return true }
            KeyEvent.KEYCODE_MEDIA_STOP -> { finish(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(30_000); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-10_000); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP -> { mp.nextChapter(); flash("Next chapter"); return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CHANNEL_DOWN -> { mp.previousChapter(); flash("Previous chapter"); return true }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_PROG_BLUE ->
                { if (withMenus) openDiscMenu() else showTitles(); return true }
            KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> { showAudio(); return true }
            KeyEvent.KEYCODE_PROG_GREEN, KeyEvent.KEYCODE_CAPTIONS -> { showSubtitles(); return true }
            KeyEvent.KEYCODE_PROG_YELLOW -> { showChapters(); return true }
            KeyEvent.KEYCODE_INFO -> { setOsdVisible(!osdOpen); return true }
        }

        if (code == KeyEvent.KEYCODE_BACK) {
            when {
                panelOpen -> hidePanel()
                osdOpen -> setOsdVisible(false)
                popupMode -> { mp.navigate(NAVIGATE_POPUP); popupMode = false }
                else -> finish()
            }
            return true
        }

        if (panelOpen) return false // normal list focus navigation

        // Remote drives the disc's own menu
        if (menu && !osdOpen) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> navigate(MediaPlayer.Navigate.Up)
                KeyEvent.KEYCODE_DPAD_DOWN -> navigate(MediaPlayer.Navigate.Down)
                KeyEvent.KEYCODE_DPAD_LEFT -> navigate(MediaPlayer.Navigate.Left)
                KeyEvent.KEYCODE_DPAD_RIGHT -> navigate(MediaPlayer.Navigate.Right)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    navigate(MediaPlayer.Navigate.Activate)
                }
                else -> return false
            }
            return true
        }

        if (!osdOpen) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { togglePause(); setOsdVisible(true); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { seekBy(-accelerated(e)); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { seekBy(accelerated(e)); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { setOsdVisible(true); return true }
            }
            return false
        }

        // OSD open: the seek bar takes left/right; buttons use normal focus.
        if (b.seek.isFocused) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { seekBy(-accelerated(e)); bumpOsd(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { seekBy(accelerated(e)); bumpOsd(); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { togglePause(); bumpOsd(); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { b.buttons.getChildAt(0)?.requestFocus(); bumpOsd(); return true }
            }
        } else if (code == KeyEvent.KEYCODE_DPAD_UP && b.buttons.focusedChild != null) {
            b.seek.requestFocus(); bumpOsd(); return true
        }
        return false
    }

    /** Holding left/right accelerates: 10 s, then 30 s, then 2 min steps. */
    private fun accelerated(e: KeyEvent): Long {
        seekStep = when {
            e.repeatCount > 20 -> 120_000
            e.repeatCount > 6 -> 30_000
            else -> 10_000
        }
        return seekStep
    }
}
