package com.serenity.lock

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A vertical wheel that snaps to the item in the middle.
 *
 * It replaces the four fixed buttons of the commitment period with a
 * continuous, scrollable time scale: scroll and the value runs from 1 hour up
 * to 7 days, let go and the wheel snaps to the nearest hour.
 *
 * The arithmetic is simple on purpose: the content of the column starts with
 * one empty slot the height of a row, the wheel shows three rows, so the row
 * in the middle is always at `scrollY + 1.5 * row` and the row with the
 * index i is reached by scrolling to `i * row`.
 */
class DurationWheel(
    context: Context,
    private val values: List<Int>,
    private val labelOf: (Int) -> String,
    initialValue: Int
) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density).toInt()

    private val rowHeight = dp(52)
    private val visibleRows = 3

    private val scroll = ScrollView(context)
    private val column = LinearLayout(context)
    private val rows = ArrayList<TextView>()

    private val ui = Handler(Looper.getMainLooper())
    private var index = 0
    private var reported = -1
    private var snapping = false

    /** Called while the wheel moves and once more when it settles. */
    var onChange: ((Int) -> Unit)? = null

    init {
        index = values.indexOfFirst { it == initialValue }.coerceAtLeast(0)
        reported = index

        column.orientation = LinearLayout.VERTICAL
        column.addView(spacer(context))
        for (v in values) {
            val t = TextView(context).apply {
                text = labelOf(v)
                textSize = 18f
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                includeFontPadding = false
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    rowHeight
                )
            }
            rows.add(t)
            column.addView(t)
        }
        column.addView(spacer(context))

        scroll.addView(column)
        scroll.isVerticalScrollBarEnabled = false
        scroll.clipToPadding = false

        scroll.setOnScrollChangeListener { _, _, sy, _, _ ->
            if (snapping) return@setOnScrollChangeListener
            val i = (sy.toFloat() / rowHeight).roundToInt().coerceIn(0, values.size - 1)
            if (i != reported) {
                reported = i
                index = i
                paint()
                onChange?.invoke(values[i])
            }
        }

        // The wheel snaps when the finger is lifted.
        scroll.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> snap()
            }
            false
        }
    }

    private fun spacer(context: Context) = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, rowHeight)
    }

    /** The whole wheel: the list plus the frame around the middle row. */
    fun view(context: Context): View {
        val frame = FrameLayout(context)
        scroll.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            rowHeight * visibleRows
        )
        frame.addView(scroll)

        // The marker of the selected row.
        val marker = View(context).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#14FFFFFF"))
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
        }
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            rowHeight,
            Gravity.CENTER_VERTICAL
        )
        lp.setMargins(dp(24), 0, dp(24), 0)
        frame.addView(marker, lp)

        paint()
        // Start at the selected row.
        scroll.post { scroll.scrollTo(0, index * rowHeight) }
        return frame
    }

    /** The value that is currently selected. */
    fun selectedValue(): Int = values[index.coerceIn(0, values.size - 1)]

    /** Moves the wheel to a given value. */
    fun selectValue(h: Int) {
        val i = values.indexOfFirst { it == h }.coerceAtLeast(0)
        index = i
        reported = i
        paint()
        scroll.post { scroll.scrollTo(0, i * rowHeight) }
        onChange?.invoke(values[i])
    }

    private fun snap() {
        val i = (scroll.scrollY.toFloat() / rowHeight).roundToInt()
            .coerceIn(0, values.size - 1)
        index = i
        reported = i
        paint()
        onChange?.invoke(values[i])
        val target = i * rowHeight
        if (abs(target - scroll.scrollY) <= 1) return
        snapping = true
        scroll.smoothScrollTo(0, target)
        ui.postDelayed({ snapping = false }, 450)
    }

    private fun paint() {
        for (i in rows.indices) {
            val selected = i == index
            rows[i].setTextColor(if (selected) Color.WHITE else Color.parseColor("#FF6A6A6A"))
            rows[i].alpha = if (selected) 1f else 0.7f
            rows[i].typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }
}
