package dev.discplayer.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.discplayer.R
import dev.discplayer.databinding.ActivityDiscBinding
import dev.discplayer.library.Disc
import dev.discplayer.library.DiscScanner
import dev.discplayer.library.Store
import dev.discplayer.player.PlayerActivity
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
        fillBadges(b.badges, disc)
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
        b.description.text = describe(disc, resume)
        b.progress.visibility = if (resume != null && resume.lengthMs > 0) View.VISIBLE else View.GONE
        b.progress.progress = ((resume?.progress ?: 0f) * 1000).toInt()

        b.actions.removeAllViews()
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
            first += action("Resume  ${formatTime(resume.timeMs)}") {
                play(if (resume.withMenus) PlayerActivity.MODE_MENUS else PlayerActivity.MODE_FEATURE, resume.title, resume.timeMs)
            }
        }
        if (disc.supportsMenus) {
            first += action(if (resume != null) "Play from start" else "Play disc") { play(PlayerActivity.MODE_MENUS) }
            action("Main feature") { play(PlayerActivity.MODE_FEATURE) }
        } else {
            first += action(if (resume != null) "Play from start" else "Play main feature") { play(PlayerActivity.MODE_FEATURE) }
        }
        first.first().requestFocus()
    }

    private fun play(mode: String, title: Int = -1, timeMs: Long = 0) {
        startActivity(Intent(this, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_PATH, disc.path)
            .putExtra(PlayerActivity.EXTRA_MODE, mode)
            .putExtra(PlayerActivity.EXTRA_TITLE, title)
            .putExtra(PlayerActivity.EXTRA_TIME, timeMs))
    }
}
