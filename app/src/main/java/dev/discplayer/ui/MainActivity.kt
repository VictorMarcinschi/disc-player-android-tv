package dev.discplayer.ui

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.discplayer.databinding.ActivityMainBinding
import dev.discplayer.databinding.ItemCardBinding
import dev.discplayer.databinding.ItemRowBinding
import dev.discplayer.library.Disc
import dev.discplayer.library.DiscScanner
import dev.discplayer.library.DiscType
import dev.discplayer.library.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "BDP.Main"

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private lateinit var store: Store
    private var discs: List<Disc> = emptyList()
    private var scanJob: Job? = null
    private var heroJob: Job? = null
    private var focusedDisc: Disc? = null
    private var focusedRow: String? = null

    private val mountReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log.i(TAG, "Storage change: ${intent.action} ${intent.data}")
            rescan()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        store = Store(this)

        b.rows.layoutManager = RowAlignLayoutManager(this)
        b.rows.itemAnimator = null
        b.rescan.setOnClickListener { rescan() }
        b.settings.setOnClickListener { showSettings() }

        discs = store.cachedLibrary()
        render()

        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 1)
        } else {
            rescan()
        }

        registerReceiver(mountReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addDataScheme("file")
        })
    }

    override fun onDestroy() {
        unregisterReceiver(mountReceiver)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // Resume points may have changed while playing.
        if (discs.isNotEmpty()) render(keepFocus = true)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) rescan()
        else {
            b.empty.visibility = View.VISIBLE
            b.emptyTitle.text = "Storage access needed"
            b.emptyBody.text = "Allow storage access so the player can read the backups on your USB drive."
        }
    }

    private fun rescan() {
        scanJob?.cancel()
        b.status.text = "Scanning drives…"
        scanJob = lifecycleScope.launch {
            val t0 = System.currentTimeMillis()
            val found = withContext(Dispatchers.IO) { DiscScanner.scanAll(this@MainActivity) }
            Log.i(TAG, "Scan found ${found.size} discs in ${System.currentTimeMillis() - t0} ms")
            store.saveLibrary(found)
            val changed = found != discs
            discs = found
            b.status.text = "${found.size} discs"
            if (changed) render()
        }
    }

    private data class Row(val title: String, val items: List<Disc>)

    /** One row per first letter: "DVD · A", "DVD · B"… Titles must stay unique, focus is restored by them. */
    private fun letterRows(category: String, type: DiscType): List<Row> =
        DiscScanner.byLetter(discs.filter { it.type == type }).map { (letter, items) -> Row("$category · $letter", items) }

    private fun render(keepFocus: Boolean = false) {
        val resumeOrder = discs.mapNotNull { d -> store.resume(d)?.let { d to it.updatedAt } }
            .sortedByDescending { it.second }.map { it.first }
        val rows = listOf(Row("Continue watching", resumeOrder)).filter { it.items.isNotEmpty() } +
            letterRows("4K Ultra HD", DiscType.UHD) +
            letterRows("Blu-ray", DiscType.BLURAY) +
            letterRows("DVD", DiscType.DVD) +
            letterRows("Video files", DiscType.MKV)
        b.empty.visibility = if (discs.isEmpty()) View.VISIBLE else View.GONE
        b.hero.visibility = if (discs.isEmpty()) View.INVISIBLE else View.VISIBLE
        val adapter = RowsAdapter(rows)
        b.rows.adapter = adapter
        if (discs.isNotEmpty()) {
            val target = if (keepFocus) focusedDisc?.takeIf { it in discs } ?: discs.first() else rows.first().items.first()
            showHero(target, immediate = true)
            // A new adapter drops the focused card, so put focus back on the same disc (in the same row if it's still there).
            val rowIndex = rows.indexOfFirst { it.title == focusedRow && target in it.items }
                .takeIf { it >= 0 } ?: rows.indexOfFirst { target in it.items }
            focusCard(rowIndex, rows[rowIndex].items.indexOf(target))
        } else {
            b.rescan.requestFocus()
        }
    }

    private fun focusCard(row: Int, col: Int) {
        b.rows.scrollToPosition(row)
        b.rows.post {
            val list = (b.rows.findViewHolderForAdapterPosition(row) as? RowsAdapter.VH)?.rb?.rowList ?: return@post
            list.scrollToPosition(col)
            list.post { list.findViewHolderForAdapterPosition(col)?.itemView?.requestFocus() ?: b.rows.requestFocus() }
        }
    }

    private fun showHero(disc: Disc, immediate: Boolean = false) {
        if (disc == focusedDisc && !immediate) return
        focusedDisc = disc
        heroJob?.cancel()
        heroJob = lifecycleScope.launch {
            if (!immediate) delay(120) // don't thrash while scrolling fast
            val episodes = store.episodes(disc)
            fillBadges(b.heroBadges, disc, episodes.size)
            b.heroTitle.text = disc.title
            b.heroSubtitle.text = describe(disc, store.resume(disc), episodes)
            Images.load(lifecycleScope, b.backdrop, disc.backdropPath, 1280) { android.graphics.drawable.ColorDrawable(0) }
        }
    }

    private fun open(disc: Disc) {
        startActivity(Intent(this, DiscActivity::class.java).putExtra(DiscActivity.EXTRA_PATH, disc.path))
    }

    private fun showSettings() {
        val labels = arrayOf(
            "Match TV refresh rate to the video (24p, 50Hz…)",
            "Audio passthrough (Dolby / DTS to a receiver or soundbar)",
            "Verbose player logging (for debugging)",
        )
        val checked = booleanArrayOf(store.matchFrameRate, store.audioPassthrough, store.verboseLogging)
        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                when (which) {
                    0 -> store.matchFrameRate = isChecked
                    1 -> store.audioPassthrough = isChecked
                    2 -> store.verboseLogging = isChecked
                }
            }
            .setPositiveButton("Done", null)
            .show()
    }

    /**
     * The rows area fits one row. Plain RecyclerView focus scrolling moves just enough to show the
     * focused card, which left the row's title hidden and the enlarged card cut off at the top, so
     * the focused row is always aligned with the top of the list instead (as TV launchers do).
     */
    private class RowAlignLayoutManager(context: Context) : LinearLayoutManager(context) {
        override fun requestChildRectangleOnScreen(
            parent: RecyclerView, child: View, rect: Rect, immediate: Boolean, focusedChildVisible: Boolean,
        ): Boolean {
            val dy = child.top - parent.paddingTop
            if (dy == 0) return false
            if (immediate) parent.scrollBy(0, dy) else parent.smoothScrollBy(0, dy)
            return true
        }
    }

    // ---- adapters ----

    private inner class RowsAdapter(val rows: List<Row>) : RecyclerView.Adapter<RowsAdapter.VH>() {
        inner class VH(val rb: ItemRowBinding) : RecyclerView.ViewHolder(rb.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val rb = ItemRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            rb.rowList.layoutManager = LinearLayoutManager(parent.context, LinearLayoutManager.HORIZONTAL, false)
            rb.rowList.itemAnimator = null
            return VH(rb)
        }

        override fun getItemCount() = rows.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val row = rows[position]
            holder.rb.rowTitle.text = row.title
            holder.rb.rowList.adapter = CardsAdapter(row.title, row.items)
        }
    }

    private inner class CardsAdapter(val rowTitle: String, val items: List<Disc>) : RecyclerView.Adapter<CardsAdapter.VH>() {
        inner class VH(val cb: ItemCardBinding) : RecyclerView.ViewHolder(cb.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val cb = ItemCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            cb.root.roundCorners(parent.context.dp(8).toFloat())
            return VH(cb)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val disc = items[position]
            val cb = holder.cb
            cb.root.contentDescription = disc.title
            Images.load(lifecycleScope, cb.cover, disc.coverPath, 320) { PosterDrawable(disc) }
            val resume = store.resume(disc)
            cb.progress.visibility = if (resume != null && resume.lengthMs > 0) View.VISIBLE else View.GONE
            cb.progress.progress = ((resume?.progress ?: 0f) * 1000).toInt()
            cb.root.setOnClickListener { open(disc) }
            cb.root.setOnFocusChangeListener { v, has ->
                v.animate().scaleX(if (has) 1.1f else 1f).scaleY(if (has) 1.1f else 1f).translationZ(if (has) 12f else 0f)
                    .setDuration(150).start()
                if (has) { focusedRow = rowTitle; showHero(disc) }
            }
        }
    }
}
