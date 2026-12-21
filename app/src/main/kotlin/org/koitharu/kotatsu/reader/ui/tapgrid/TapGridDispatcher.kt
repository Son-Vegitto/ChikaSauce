package org.koitharu.kotatsu.reader.ui.tapgrid

import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.reader.domain.TapGridArea
import kotlin.math.roundToInt

class TapGridDispatcher(
	private val rootView: View,
	private val listener: OnGridTouchListener,
) : GestureDetector.SimpleOnGestureListener() {

	private val detector = GestureDetector(rootView.context, this)
	private var isDispatching = false
	private var pendingHold: Runnable? = null
	private var holding = false
	private val slop = ViewConfiguration.get(rootView.context).scaledTouchSlop
	private var downX = 0f
	private var downY = 0f
	private var draggingBubble = false
	private var dismissedBubble = false
	private var dismissingBubble = false

	init {
		detector.setIsLongpressEnabled(true)
		detector.setOnDoubleTapListener(this)
	}

	// Once a bubble opens, the rest of that drag belongs to it, not the pager.
	fun dispatchTouchEvent(event: MotionEvent, bubbleVisible: Boolean): Boolean {
		when (event.actionMasked) {
			MotionEvent.ACTION_DOWN -> {
				cancelHold()
				// A tap just closes the previous bubble. A hold can still open another.
				dismissedBubble = bubbleVisible
				isDispatching = listener.onProcessTouch(event.rawX.toInt(), event.rawY.toInt())
				dismissingBubble = bubbleVisible && isDispatching
			}
			MotionEvent.ACTION_MOVE -> if (holding && bubbleVisible) {
				// GestureDetector stops reporting scrolls after Android's long press.
				val dx = event.rawX - downX
				val dy = event.rawY - downY
				if (dx * dx + dy * dy > slop * slop) draggingBubble = true
				return true
			}
			MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> cancelHold()
			MotionEvent.ACTION_UP -> {
				val confirmed = event.eventTime - event.downTime >= HOLD_MS
				if (confirmed) pendingHold?.run()
				clearPendingHold()
				if (holding && (!confirmed || draggingBubble)) listener.onBubbleCancel()
				draggingBubble = false
				val consumed = holding && confirmed
				holding = false
				if (consumed) {
					isDispatching = false
					val cancel = MotionEvent.obtain(event)
					cancel.action = MotionEvent.ACTION_CANCEL
					detector.onTouchEvent(cancel)
					cancel.recycle()
					dismissingBubble = false
					return true
				}
			}
		}
		detector.onTouchEvent(event)
		val consumed = dismissingBubble
		if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
			dismissingBubble = false
		}
		return consumed
	}

	override fun onDown(e: MotionEvent): Boolean {
		// Android calls onDoubleTapEvent first on the second down.
		if (!isDispatching) return false
		downX = e.rawX
		downY = e.rawY
		val downTime = e.downTime
		val hold = Runnable {
			clearPendingHold()
			// Prepare early, but leave short taps available to the normal gesture detector.
			holding = isDispatching && listener.onBubbleHold(downX, downY, downTime + HOLD_MS)
		}
		pendingHold = hold
		rootView.postDelayed(hold, downTime + PREPARE_MS - SystemClock.uptimeMillis())
		return false
	}

	override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
		cancelHold()
		return false
	}

	override fun onDoubleTap(e: MotionEvent): Boolean {
		if (isDispatching && !dismissedBubble && !holding) {
			listener.onDoubleTap(e.rawX, e.rawY)
		}
		return super.onDoubleTap(e)
	}

	private fun clearPendingHold() {
		pendingHold?.let(rootView::removeCallbacks)
		pendingHold = null
	}

	fun cancelHold() {
		clearPendingHold()
		isDispatching = false
		draggingBubble = false
		if (holding) listener.onBubbleCancel()
		holding = false
	}

	override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
		if (!isDispatching || holding) {
			return true
		}
		val rawX = event.rawX
		val rawY = event.rawY
		if (dismissedBubble) {
			return if (listener.shouldDispatchTapAfterBubbleDismiss()) {
				dispatchTap(rawX, rawY)
			} else {
				listener.onBubbleTapWhileOpen(rawX, rawY)
				true
			}
		}
		if (listener.onContentTap(rawX, rawY)) {
			return true
		}
		if (listener.onBubbleTap(rawX, rawY) {
				dispatchTap(rawX, rawY)
			}
		) {
			return true
		}
		return dispatchTap(rawX, rawY)
	}

	private fun dispatchTap(rawX: Float, rawY: Float): Boolean {
		val area = getArea(rawX, rawY) ?: return false
		val location = IntArray(2)
		rootView.getLocationOnScreen(location)
		val horizontalFraction = ((rawX - location[0]) / rootView.width.coerceAtLeast(1)).coerceIn(0f, 1f)
		return listener.onGridTouch(area, horizontalFraction)
	}

	override fun onDoubleTapEvent(e: MotionEvent): Boolean {
		if (dismissedBubble) {
			dismissedBubble = false
			dismissingBubble = false
			listener.onBubbleCancel()
		}
		isDispatching = false // ignore long press after double tap
		return super.onDoubleTapEvent(e)
	}

	override fun onLongPress(event: MotionEvent) {
		pendingHold?.run()
		if (isDispatching && !holding) {
			if (listener.onContentLongPress(event.rawX, event.rawY)) {
				rootView.hapticFeedback(HapticEffect.LONG_PRESS)
				return
			}
			val area = getArea(event.rawX, event.rawY) ?: return
			if (listener.onGridLongTouch(area)) {
				rootView.hapticFeedback(HapticEffect.LONG_PRESS)
			}
		}
	}

	private fun getArea(rawX: Float, rawY: Float): TapGridArea? {
		val width = rootView.width
		val height = rootView.height
		if (height <= 0 || width <= 0) {
			return null
		}
		// raw coordinates are screen-based; in split-screen or a freeform window the reader isn't at 0,0
		val location = IntArray(2)
		rootView.getLocationOnScreen(location)
		val x = rawX - location[0]
		val y = rawY - location[1]
		val xIndex = (x * 2f / width).roundToInt()
		val yIndex = (y * 2f / height).roundToInt()
		val area = when (xIndex) {
			0 -> when (yIndex) { // LEFT
				0 -> TapGridArea.TOP_LEFT
				1 -> TapGridArea.CENTER_LEFT
				2 -> TapGridArea.BOTTOM_LEFT
				else -> null
			}

			1 -> when (yIndex) { // CENTER
				0 -> TapGridArea.TOP_CENTER
				1 -> TapGridArea.CENTER
				2 -> TapGridArea.BOTTOM_CENTER
				else -> null
			}

			2 -> when (yIndex) { // RIGHT
				0 -> TapGridArea.TOP_RIGHT
				1 -> TapGridArea.CENTER_RIGHT
				2 -> TapGridArea.BOTTOM_RIGHT
				else -> null
			}

			else -> null
		}
		assert(area != null) { "Invalid area ($xIndex, $yIndex)" }
		return area
	}

	interface OnGridTouchListener {

		fun onGridTouch(area: TapGridArea, horizontalFraction: Float): Boolean

		fun onDoubleTap(rawX: Float, rawY: Float) = Unit

		fun onGridLongTouch(area: TapGridArea): Boolean

		fun onProcessTouch(rawX: Int, rawY: Int): Boolean

		fun onBubbleHold(rawX: Float, rawY: Float, showAt: Long): Boolean

		fun onBubbleCancel()

		/** Claim a tap while checking for a speech bubble; [onMiss] preserves ordinary tap behavior. */
		fun onBubbleTap(rawX: Float, rawY: Float, onMiss: () -> Unit): Boolean = false

		/** A tap on something in the page itself, such as a link, which wins over the tap zones. */
		fun onContentTap(rawX: Float, rawY: Float): Boolean = false

		/** A long-press on something in the page itself, such as text, which wins over the tap zones. */
		fun onContentLongPress(rawX: Float, rawY: Float): Boolean = false

		/** Sequential stepping can use the tap zone that dismissed its active bubble. */
		fun shouldDispatchTapAfterBubbleDismiss(): Boolean = false

		/** A regular bubble zoom may switch directly to a different bubble on the same page. */
		fun onBubbleTapWhileOpen(rawX: Float, rawY: Float) = Unit
	}

	private companion object {
		const val PREPARE_MS = 150L
		const val HOLD_MS = 250L
	}
}
