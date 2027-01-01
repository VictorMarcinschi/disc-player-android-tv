package dev.discplayer.ui

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import androidx.recyclerview.widget.RecyclerView

/**
 * A horizontal row of cards with predictable remote navigation. By default, moving UP into a row
 * focuses its last card, and RIGHT at the end of a row jumps to the Settings button; with one short
 * row per letter both happened all the time. Here UP/DOWN enter a row at its first visible card,
 * and LEFT/RIGHT stop at the ends.
 */
class CardRowView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : RecyclerView(context, attrs) {

    private fun firstCard(): View? =
        (0 until childCount).map(::getChildAt).filter { it.left >= 0 }.minByOrNull { it.left }

    override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int) {
        val card = firstCard()
        if (hasFocus() || card == null) super.addFocusables(views, direction, focusableMode)
        else card.addFocusables(views, direction, focusableMode)
    }

    override fun onRequestFocusInDescendants(direction: Int, previouslyFocusedRect: Rect?): Boolean =
        firstCard()?.requestFocus() ?: super.onRequestFocusInDescendants(direction, previouslyFocusedRect)

    override fun focusSearch(focused: View, direction: Int): View? {
        val next = super.focusSearch(focused, direction)
        val sideways = direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT
        return if (sideways && (next == null || findContainingItemView(next) == null)) focused else next
    }
}
