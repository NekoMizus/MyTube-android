package io.github.nekomizus.mytube.player

import android.annotation.SuppressLint
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView

internal fun seekTarget(position: Long, duration: Long, forward: Boolean): Long {
    val end = duration.coerceAtLeast(0)
    val current = position.coerceIn(0, end)
    return if (forward) current + minOf(10_000, end - current) else (current - 10_000).coerceAtLeast(0)
}

// Child buttons and the scrubber get first refusal. Only the bare video surface handles gestures.
// Single taps call performClick above the touch listener. Seeking follows physical sides in RTL too.
@SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
@OptIn(UnstableApi::class)
internal fun PlayerView.enableSeeking(cancelCountdown: () -> Unit) {
    val feedback = TextView(context).apply {
        visibility = View.GONE
        setBackgroundColor(0xb0000000.toInt())
        setTextColor(android.graphics.Color.WHITE)
        textSize = 18f
        val inset = (resources.displayMetrics.density * 16).toInt()
        setPadding(inset, inset, inset, inset)
    }
    addView(feedback, FrameLayout.LayoutParams(-2, -2))
    val hide = Runnable { feedback.visibility = View.GONE }
    val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean = performClick()
        override fun onDoubleTap(e: MotionEvent): Boolean {
            val active = player ?: return false
            if (active.duration <= 0 || !active.isCurrentMediaItemSeekable) return false
            val right = e.x >= width / 2f
            cancelCountdown()
            active.seekTo(seekTarget(active.currentPosition, active.duration, right))
            val side = if (right) Gravity.RIGHT else Gravity.LEFT
            feedback.layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or side)
            feedback.text = context.getString(if (right) io.github.nekomizus.mytube.R.string.seek_forward
                else io.github.nekomizus.mytube.R.string.seek_back)
            feedback.visibility = View.VISIBLE
            feedback.removeCallbacks(hide)
            feedback.postDelayed(hide, 700)
            return true
        }
    })
    setOnTouchListener { _, event -> gestures.onTouchEvent(event) }
}
