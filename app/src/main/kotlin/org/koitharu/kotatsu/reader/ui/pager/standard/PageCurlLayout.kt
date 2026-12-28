package org.koitharu.kotatsu.reader.ui.pager.standard

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.core.view.children
import androidx.viewpager2.widget.ViewPager2
import org.koitharu.kotatsu.core.util.ext.recyclerView
import org.koitharu.kotatsu.reader.ui.pager.PageCurlGestureDecision
import org.koitharu.kotatsu.reader.ui.pager.PageCurlGestureTracker
import org.koitharu.kotatsu.reader.ui.pager.pageCurlDragProgress
import org.koitharu.kotatsu.reader.ui.pager.pageCurlTurnVelocity
import org.koitharu.kotatsu.reader.ui.pager.shouldCompletePageCurl
import kotlin.math.abs

/**
 * Hosts the reader pager and the curl overlay. Horizontal drags that start on an unzoomed page
 * are intercepted only when the curl animation is enabled and no guided stepping is active, so all
 * normal taps, two-finger gestures and pager gestures keep working unchanged.
 */
class PageCurlLayout @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

	private var pager: ViewPager2? = null
	private var overlay: PageCurlOverlayView? = null
	private var isRightToLeft: () -> Boolean = { false }
	private var isCurlEnabled: () -> Boolean = { false }
	private var isGuidedSteppingActive: () -> Boolean = { false }
	private var isCurrentZoomed: () -> Boolean = { false }

	private val slop = ViewConfiguration.get(context).scaledTouchSlop
	private val gestureTracker = PageCurlGestureTracker(slop.toFloat())
	private var pendingGesture = false
	private var consumeGesture = false
	private var dragging = false
	private var activeForward = true
	private var activeTarget = -1
	private var activeRightToLeft = false
	private var velocityTracker: VelocityTracker? = null
	private var animator: ValueAnimator? = null
	private var animatingForward = true
	private var animatingTarget = -1
	private var animatingRightToLeft = false
	private var animatorCompleting = false
	private var curlProgress = 0f

	fun bind(
		pager: ViewPager2,
		overlay: PageCurlOverlayView,
		isRightToLeft: () -> Boolean,
		isCurlEnabled: () -> Boolean,
		isGuidedSteppingActive: () -> Boolean,
		isCurrentZoomed: () -> Boolean,
	) {
		this.pager = pager
		this.overlay = overlay
		this.isRightToLeft = isRightToLeft
		this.isCurlEnabled = isCurlEnabled
		this.isGuidedSteppingActive = isGuidedSteppingActive
		this.isCurrentZoomed = isCurrentZoomed
	}

	fun cancelCurl() {
		animator?.cancel()
		animator = null
		animatorCompleting = false
		gestureTracker.reset()
		pendingGesture = false
		consumeGesture = false
		dragging = false
		curlProgress = 0f
		recycleVelocity()
		overlay?.clear()
	}

	fun startTurnTo(targetIndex: Int): Boolean {
		if (animator != null) {
			if (animatorCompleting) {
				val target = animatingTarget
				animator?.cancel()
				animator = null
				finishTurn(target)
			} else {
				cancelCurl()
			}
		}
		if (dragging || overlay?.isActive() == true) return false
		if (!canCurl()) return false
		val pager = pager ?: return false
		val current = pager.currentItem
		if (targetIndex == current || abs(targetIndex - current) != 1) return false
		val count = pager.adapter?.itemCount ?: return false
		if (targetIndex !in 0 until count) return false
		val rtl = isRightToLeft()
		val forward = if (rtl) targetIndex < current else targetIndex > current
		if (!beginSnapshots(current, targetIndex, forward, rtl, 0f)) return false
		animatingForward = forward
		animatingTarget = targetIndex
		animatingRightToLeft = rtl
		curlProgress = 0f
		animateProgress(1f, 260) {
			finishTurn(targetIndex)
		}
		return true
	}

	private fun canCurl(): Boolean {
		val pager = pager ?: return false
		val overlay = overlay ?: return false
		if (pager.orientation != ViewPager2.ORIENTATION_HORIZONTAL) return false
		if (!isCurlEnabled()) return false
		if (isGuidedSteppingActive()) return false
		if (isCurrentZoomed()) return false
		if (pager.adapter?.itemCount ?: 0 < 2) return false
		if (!overlay.isAttachedToWindow) return false
		return true
	}

	override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
		val pager = pager ?: return false
		if (animator != null || dragging || overlay?.isActive() == true) {
			// A turn in flight owns the gesture until it settles.
			if (ev.actionMasked != MotionEvent.ACTION_DOWN) {
				if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
					if (animator == null) {
						dragging = false
						overlay?.clear()
					}
				}
				return true
			}
			// A new touch settles the previous turn instead of dropping it or letting the pager
			// fall back to its default slide. Then track this new gesture normally below.
			if (animator != null && animatorCompleting) {
				val target = animatingTarget
				animator?.cancel()
				animator = null
				finishTurn(target)
			} else {
				cancelCurl()
			}
		}
		when (ev.actionMasked) {
			MotionEvent.ACTION_DOWN -> {
				gestureTracker.reset()
				pendingGesture = false
				consumeGesture = false
				dragging = false
				recycleVelocity()
				if (canCurl()) {
					gestureTracker.start(ev.x, ev.y)
					velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
				}
			}

			MotionEvent.ACTION_MOVE -> {
				if (!gestureTracker.isTracking) return false
				if (ev.pointerCount > 1) {
					// Let pinch and other multi-pointer gestures reach the page.
					gestureTracker.reset()
					recycleVelocity()
					return false
				}
				velocityTracker?.addMovement(ev)
				when (gestureTracker.move(ev.x, ev.y)) {
					PageCurlGestureDecision.CLAIM_GESTURE -> {
						// Own vertical-first drags so ViewPager2 cannot steal the horizontal part.
						pendingGesture = true
						return true
					}

					PageCurlGestureDecision.START_CURL -> {
						// Use the gesture delta, never the absolute pointer position: absolute x changes
						// the detected direction and makes the curl jump from a bogus initial progress.
						val dragX = gestureTracker.dragX(ev.x)
						if (startCurlAt(pager, dragX)) return true
						gestureTracker.reset()
						recycleVelocity()
						return false
					}

					else -> Unit
				}
			}

			MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
				gestureTracker.reset()
				pendingGesture = false
				consumeGesture = false
				dragging = false
				recycleVelocity()
			}
		}
		return false
	}

	override fun onTouchEvent(ev: MotionEvent): Boolean {
		if (animator != null) return true
		if (!dragging) {
			if (consumeGesture) {
				if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
					consumeGesture = false
					gestureTracker.reset()
					recycleVelocity()
				}
				return true
			}
			if (!pendingGesture) return false
			when (ev.actionMasked) {
				MotionEvent.ACTION_MOVE -> {
					if (ev.pointerCount > 1) {
						pendingGesture = false
						consumeGesture = true
						gestureTracker.reset()
						recycleVelocity()
						return true
					}
					velocityTracker?.addMovement(ev)
					if (gestureTracker.move(ev.x, ev.y) == PageCurlGestureDecision.START_CURL) {
						pendingGesture = false
						val pager = pager
						val dragX = gestureTracker.dragX(ev.x)
						if (pager == null || !startCurlAt(pager, dragX)) {
							consumeGesture = true
							gestureTracker.reset()
							recycleVelocity()
						}
					}
					return true
				}

				MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
					pendingGesture = false
					gestureTracker.reset()
					recycleVelocity()
					return true
				}
			}
			return true
		}
		velocityTracker?.addMovement(ev)
		when (ev.actionMasked) {
			MotionEvent.ACTION_MOVE -> {
				val dx = gestureTracker.dragX(ev.x)
				val progress = pageCurlDragProgress(
					dx,
					width.toFloat(),
					activeRightToLeft,
					activeForward,
				)
				curlProgress = progress
				overlay?.updateProgress(activeForward, progress)
				return true
			}

			MotionEvent.ACTION_UP -> {
				val dx = gestureTracker.dragX(ev.x)
				val progress = pageCurlDragProgress(
					dx,
					width.toFloat(),
					activeRightToLeft,
					activeForward,
				)
				val tracker = velocityTracker
				var velocityX = 0f
				if (tracker != null) {
					tracker.computeCurrentVelocity(1000)
					velocityX = tracker.xVelocity
				}
				val turnVelocity = pageCurlTurnVelocity(velocityX, activeRightToLeft, activeForward)
				val complete = shouldCompletePageCurl(progress, turnVelocity)
				dragging = false
				gestureTracker.reset()
				recycleVelocity()
				animatingForward = activeForward
				animatingTarget = activeTarget
				animatingRightToLeft = activeRightToLeft
				animateProgress(if (complete) 1f else 0f, if (complete) 260 else 180) {
					if (complete) {
						finishTurn(activeTarget)
					} else {
						overlay?.clear()
					}
				}
				return true
			}

			MotionEvent.ACTION_CANCEL -> {
				dragging = false
				gestureTracker.reset()
				recycleVelocity()
				animateProgress(0f, 180) {
					overlay?.clear()
				}
				return true
			}
		}
		return true
	}

	private fun startCurlAt(pager: ViewPager2, dragX: Float): Boolean {
		if (!canCurl()) return false
		val rtl = isRightToLeft()
		val forward = if (rtl) dragX > 0f else dragX < 0f
		val target = targetIndex(pager.currentItem, forward, rtl)
		val count = pager.adapter?.itemCount ?: 0
		if (target !in 0 until count) {
			// At the first/last page let ViewPager2 handle the overscroll.
			return false
		}
		val progress = pageCurlDragProgress(dragX, width.toFloat(), rtl, forward)
		if (!beginSnapshots(pager.currentItem, target, forward, rtl, progress)) return false
		activeForward = forward
		activeTarget = target
		activeRightToLeft = rtl
		dragging = true
		return true
	}

	private fun targetIndex(current: Int, forward: Boolean, rtl: Boolean): Int = when {
		forward && rtl -> current - 1
		forward -> current + 1
		rtl -> current + 1
		else -> current - 1
	}

	private fun beginSnapshots(
		current: Int,
		target: Int,
		forward: Boolean,
		rtl: Boolean,
		progress: Float,
	): Boolean {
		val pager = pager ?: return false
		val overlay = overlay ?: return false
		val currentView = pageView(pager, current) ?: return false
		val targetView = pageView(pager, target) ?: return false
		val currentBitmap = capture(currentView, width, height) ?: return false
		val targetBitmap = capture(targetView, width, height)
		if (targetBitmap == null) {
			currentBitmap.recycle()
			return false
		}
		val top = if (forward) currentBitmap else targetBitmap
		val under = if (forward) targetBitmap else currentBitmap
		// Both snapshots are captured at the overlay size so no live page view is touched.
		val peelingFromRight = !rtl
		overlay.begin(
			top = top,
			under = under,
			isPeelingFromRight = peelingFromRight,
			initialProgress = progress,
		)
		curlProgress = progress
		overlay.updateProgress(forward, progress)
		return true
	}

	private fun pageView(pager: ViewPager2, position: Int): View? {
		val recycler = pager.recyclerView ?: return null
		recycler.findViewHolderForAdapterPosition(position)?.let { return it.itemView }
		// A just-attached neighbour can still be found among the visible children.
		for (child in recycler.children) {
			val pos = recycler.getChildAdapterPosition(child)
			if (pos == position) return child
		}
		return null
	}

	private fun capture(view: View, targetWidth: Int, targetHeight: Int): Bitmap? {
		val viewWidth = view.width
		val viewHeight = view.height
		if (viewWidth <= 0 || viewHeight <= 0) return null
		val w = targetWidth.takeIf { it > 0 } ?: viewWidth
		val h = targetHeight.takeIf { it > 0 } ?: viewHeight
		return runCatching {
			val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
			val canvas = Canvas(bitmap)
			canvas.scale(w / viewWidth.toFloat(), h / viewHeight.toFloat())
			view.draw(canvas)
			bitmap
		}.getOrNull()
	}

	private fun animateProgress(target: Float, duration: Long, onEnd: () -> Unit) {
		animator?.cancel()
		animatorCompleting = target > 0.5f
		val animator = ValueAnimator.ofFloat(curlProgress, target).apply {
			this.duration = duration
			interpolator = DecelerateInterpolator()
			addUpdateListener { valueAnimator ->
				val value = valueAnimator.animatedValue as Float
				curlProgress = value
				overlay?.updateProgress(animatingForward, value)
			}
			addListener(object : AnimatorListenerAdapter() {
				private var cancelled = false

				override fun onAnimationCancel(animation: Animator) {
					cancelled = true
				}

				override fun onAnimationEnd(animation: Animator) {
					if (this@PageCurlLayout.animator === animation) this@PageCurlLayout.animator = null
					if (cancelled) return
					onEnd()
				}
			})
		}
		this.animator = animator
		animator.start()
	}

	private fun finishTurn(target: Int) {
		val pager = pager ?: return
		val count = pager.adapter?.itemCount ?: 0
		if (target in 0 until count) {
			pager.setCurrentItem(target, false)
		}
		overlay?.clear()
		curlProgress = 0f
		dragging = false
		pendingGesture = false
		consumeGesture = false
		animatorCompleting = false
		gestureTracker.reset()
	}

	private fun recycleVelocity() {
		velocityTracker?.recycle()
		velocityTracker = null
	}

	override fun onDetachedFromWindow() {
		cancelCurl()
		super.onDetachedFromWindow()
	}
}
