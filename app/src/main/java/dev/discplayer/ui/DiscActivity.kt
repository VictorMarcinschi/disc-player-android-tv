package dev.discplayer.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.discplayer.R
import dev.discplayer.databinding.ActivityDiscBinding
import dev.discplayer.databinding.ItemPanelBinding
import dev.discplayer.library.Disc
import dev.discplayer.library.DiscScanner
import dev.discplayer.library.DiscTitle
import dev.discplayer.library.Episodes
import dev.discplayer.library.TitleProbe
import dev.discplayer.library.Store
import dev.discplayer.player.PlayerActivity
import kotlinx.coroutines.launch
import java.io.File

class DiscActivity : AppCompatActivity() {
    companion object { const val EXTRA_PATH = "path" }

    private lateinit var b: ActivityDiscBinding
    private lateinit var store: Store
    private lateinit var disc: Disc

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityDiscBinding.inflate(layoutInflater)
        setContentView(b.root)
        store = Store(this)
        val path = intent.getStringExtra(EXTRA_PATH) ?: return finish()
        disc = store.cachedLibrary().firstOrNull { it.path == path }
            ?: DiscScanner.identify(File(path)) ?: return finish()

        b.cover.roundCorners(dp(8).toFloat())
        fillBadges(b.badges, disc, store.episodes(disc).size)
        b.title.text = disc.title
        b.path.text = disc.path
        Images.load(lifecycleScope, b.cover, disc.coverPath, 400) { PosterDrawable(disc) }
        Images.load(lifecycleScope, b.backdrop, disc.backdropPath, 1280) { android.graphics.drawable.ColorDrawable(0) }
    }

    override fun onResume() {
        super.onResume()
        if (::disc.isInitialized) buildActions()
    }

    private fun buildActions() {
        val resume = store.resume(disc)
        val titles = store.titles(disc)
        b.actions.removeAllViews()
        if (titles == null && !probeFailed) {
            // First visit: find out whether this is a TV disc before offering how to play it.
            b.description.text = describe(disc, resume) + "\nReading disc…"
            probe()
            return
        }
        val episodes = titles?.let { Episodes.detect(it) } ?: emptyList()
        fillBadges(b.badges, disc, episodes.size)
        b.description.text = describe(disc, resume, episodes)
        b.progress.visibility = if (resume != null && resume.lengthMs > 0) View.VISIBLE else View.GONE
        b.progress.progress = ((resume?.progress ?: 0f) * 1000).toInt()

        fun action(label: String, onClick: () -> Unit): TextView {
            val tv = TextView(this, null, 0, R.style.ActionButton)
            tv.text = label
            tv.setOnClickListener { onClick() }
            b.actions.addView(tv, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)).apply { marginEnd = dp(14) })
            return tv
        }

        val first = mutableListOf<TextView>()
        if (resume != null) {
            val resumeEp = episodes.indexOf(resume.title)
            val label = if (resumeEp >= 0) "Resume episode ${resumeEp + 1}" + (if (resume.timeMs > 0) "  ${formatTime(resume.timeMs)}" else "")
                else "Resume  ${formatTime(resume.timeMs)}"
            first += action(label) {
                val ep = resumeEp
                when {
                    resume.withMenus -> play(PlayerActivity.MODE_MENUS, resume.title, resume.timeMs)
                    ep >= 0 -> play(PlayerActivity.MODE_FEATURE, resume.title, resume.timeMs, episodes, ep)
                    else -> play(PlayerActivity.MODE_FEATURE, resume.title, resume.timeMs)
                }
            }
        }
        if (episodes.isNotEmpty()) {
            first += action("Play all episodes") { play(PlayerActivity.MODE_FEATURE, episodes = episodes, episode = 0) }
            action("Select episode") { pickEpisode(titles!!, episodes) }
            if (disc.supportsMenus) action("Disc menu") { play(PlayerActivity.MODE_MENUS) }
        } else if (disc.supportsMenus) {
            first += action(if (resume != null) "Play from start" else "Play disc") { play(PlayerActivity.MODE_MENUS) }
            action("Main video") { play(PlayerActivity.MODE_FEATURE) }
        } else {
            first += action(if (resume != null) "Play from start" else "Play main video") { play(PlayerActivity.MODE_FEATURE) }
        }
        first.first().requestFocus()
    }

    private var probeFailed = false
    private var probing: kotlinx.coroutines.Job? = null

    private fun probe() {
        if (probing?.isActive == true) return
        probing = lifecycleScope.launch {
            val titles = TitleProbe.probe(this@DiscActivity, disc)
            if (titles != null) store.saveTitles(disc, titles) else probeFailed = true
            buildActions()
        }
    }

    /** A list of focusable rows (like the player's side panel), so the remote's focus is always visible. */
    private fun pickEpisode(titles: List<DiscTitle>, episodes: List<Int>) {
        val current = store.resume(disc)?.title
        val list = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(12))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Select an episode")
            .setView(android.widget.ScrollView(this).apply { addView(list) })
            .create()
        var focus: View? = null
        episodes.forEachIndexed { i, t ->
            val row = ItemPanelBinding.inflate(layoutInflater, list, false)
            row.label.text = "Episode ${i + 1}"
            row.sublabel.text = formatTime(titles.firstOrNull { it.index == t }?.durationMs ?: 0)
            row.sublabel.visibility = View.VISIBLE
            row.check.visibility = if (t == current) View.VISIBLE else View.INVISIBLE
            row.root.setOnClickListener { dialog.dismiss(); play(PlayerActivity.MODE_FEATURE, episodes = episodes, episode = i) }
            list.addView(row.root)
            if (t == current || focus == null) focus = row.root
        }
        dialog.setOnShowListener { focus?.requestFocus() }
        dialog.show()
    }

    /** [episodes] (libVLC title indices) makes the player go on to the next episode when one ends. */
    private fun play(mode: String, title: Int = -1, timeMs: Long = 0, episodes: List<Int> = emptyList(), episode: Int = 0) {
        startActivity(Intent(this, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_PATH, disc.path)
            .putExtra(PlayerActivity.EXTRA_MODE, mode)
            .putExtra(PlayerActivity.EXTRA_TITLE, title)
            .putExtra(PlayerActivity.EXTRA_TIME, timeMs)
            .putExtra(PlayerActivity.EXTRA_EPISODES, episodes.toIntArray())
            .putExtra(PlayerActivity.EXTRA_EPISODE, episode))
    }
}
