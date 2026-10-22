package dev.discplayer.player

import android.app.Activity
import android.os.Build
import android.util.Log
import android.view.Display
import kotlin.math.abs
import kotlin.math.roundToInt

private const val TAG = "BDP.Display"

/**
 * Switches the TV output to a refresh rate that matches the video (23.976p film,
 * 25/50 Hz PAL DVDs, ...) so motion is judder-free, like a disc player in
 * "24p True Cinema" mode. Restores the original mode on exit.
 */
class DisplayModeMatcher(private val activity: Activity) {
    private var originalModeId = 0
    private var appliedFps = 0f

    @Suppress("DEPRECATION")
    private val display: Display? get() =
        if (Build.VERSION.SDK_INT >= 30) activity.display else activity.windowManager.defaultDisplay

    fun describeCurrent(): String {
        val m = display?.mode ?: return "?"
        return "${m.physicalWidth}x${m.physicalHeight}@${"%.3f".format(m.refreshRate)}"
    }

    fun match(fps: Float) {
        val disp = display ?: return
        if (fps <= 0f || abs(fps - appliedFps) < 0.01f) return
        val current = disp.mode
        if (originalModeId == 0) originalModeId = current.modeId
        val modes = disp.supportedModes
        Log.i(TAG, "Video fps=$fps; current=${describeCurrent()}; modes=" +
            modes.joinToString { "${it.modeId}:${it.physicalWidth}x${it.physicalHeight}@${"%.3f".format(it.refreshRate)}" })

        // Same resolution as the current output (the TV panel is 4K; never drop resolution).
        val sameRes = modes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
        val best = sameRes
            .mapNotNull { m ->
                val ratio = m.refreshRate / fps
                val mult = ratio.roundToInt()
                if (mult < 1) return@mapNotNull null
                val err = abs(ratio - mult) / mult
                if (err > 0.002f) null else m to (mult * 100 + (err * 1e5f).toInt()) // prefer exact, then lowest multiple
            }
            .minByOrNull { it.second }?.first
        if (best == null) {
            Log.i(TAG, "No matching refresh rate for $fps fps")
            return
        }
        appliedFps = fps
        if (best.modeId == current.modeId) return
        Log.i(TAG, "Switching to mode ${best.modeId} (${best.refreshRate} Hz)")
        val lp = activity.window.attributes
        lp.preferredDisplayModeId = best.modeId
        activity.window.attributes = lp
    }

    fun restore() {
        if (originalModeId == 0) return
        val lp = activity.window.attributes
        lp.preferredDisplayModeId = 0
        activity.window.attributes = lp
        appliedFps = 0f
    }
}
