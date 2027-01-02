package org.koitharu.kotatsu.reader.ui.pager.standard

import android.content.Context
import android.graphics.Canvas
import android.graphics.PointF
import android.os.Handler
import android.util.AttributeSet
import android.view.MotionEvent
import com.davemorrissey.labs.subscaleview.DefaultOnStateChangedListener
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import java.lang.reflect.Field
import kotlin.math.abs

class ReaderPageImageView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
) : SubsamplingScaleImageView(context, attrs), DefaultOnStateChangedListener {

	private var defaultScale = 0f
	private var defaultCenter: PointF? = null
	private var defaultMaxScale = 0f
	private var guidedTransitionRunning = false
	private var guidedPanelActive = false
	private var lastObservedScale = 0f
	private var pendingDoubleTapZoomOut = false
	private var cameraScale = 0f
	private var cameraCenter: PointF? = null
	private var hasPendingCamera = false
	private var cameraRequestVersion = 0L
	private var handlingPanelExit = false
	private val animField = field("anim")
	private val animOriginField = try {
		Class.forName("com.davemorrissey.labs.subscaleview.internal.Anim")
			.getDeclaredField("origin").apply { isAccessible = true }
	} catch (_: Exception) {
		null
	}
	private val animScaleEndField = try {
		Class.forName("com.davemorrissey.labs.subscaleview.internal.Anim")
			.getDeclaredField("scaleEnd").apply { isAccessible = true }
	} catch (_: Exception) {
		null
	}
	private val animCenterEndField = try {
		Class.forName("com.davemorrissey.labs.subscaleview.internal.Anim")
			.getDeclaredField("sCenterEnd").apply { isAccessible = true }
	} catch (_: Exception) {
		null
	}
	private val preDrawMethod = try {
		SubsamplingScaleImageView::class.java.getDeclaredMethod("preDraw").apply {
			isAccessible = true
		}
	} catch (_: Exception) {
		null
	}
	private val pendingScaleField = field("pendingScale")
	private val pendingCenterField = field("sPendingCenter")
	private val touchEventDelegateField = field("touchEventDelegate")
	private val isPanningField = field("isPanning")
	private val isZoomingField = field("isZooming")
	private val isQuickScalingField = field("isQuickScaling")
	private val quickScaleMovedField = field("quickScaleMoved")
	private val scaleStartField = field("scaleStart")
	private val vTranslateStartField = field("vTranslateStart")
	private val vTranslateBeforeField = field("vTranslateBefore")
	private val vCenterStartField = field("vCenterStart")
	private val vDistStartField = field("vDistStart")
	private val quickScaleVStartField = field("quickScaleVStart")
	private val quickScaleSCenterField = field("quickScaleSCenter")
	private val quickScaleVLastPointField = field("quickScaleVLastPoint")
	private val quickScaleLastDistanceField = field("quickScaleLastDistance")
	private val touchHandlerField = try {
		Class.forName("com.davemorrissey.labs.subscaleview.internal.TouchEventDelegate")
			.getDeclaredField("handler").apply { isAccessible = true }
	} catch (_: Exception) {
		null
	}
	private val minScaleField = try {
		SubsamplingScaleImageView::class.java.getDeclaredField("_minScale").apply { isAccessible = true }
	} catch (_: Exception) {
		null
	}

	/** Called after a double-tap or pinch zooms back out to the full-page viewport. */
	var onPanelModeExit: (() -> Unit)? = null

	init {
		onStateChangedListener = this
	}

	fun setDefaultViewport(scale: Float, center: PointF) {
		if (scale <= 0f) return
		guidedTransitionRunning = false
		guidedPanelActive = false
		pendingDoubleTapZoomOut = false
		handlingPanelExit = false
		defaultScale = scale
		defaultCenter = PointF(center)
		defaultMaxScale = if (maxScale > 0f) maxScale else 0f
		lastObservedScale = scale
		hasPendingCamera = false
		cameraRequestVersion++
		cameraScale = scale
		cameraCenter = PointF(center)
	}

	fun updateDefaultScaleAndCenter(scale: Float, center: PointF) {
		if (scale <= 0f) return
		defaultScale = boundScale(scale)
		defaultCenter = PointF(center)
	}

	fun resetToDefaultViewport() {
		guidedTransitionRunning = false
		guidedPanelActive = false
		pendingDoubleTapZoomOut = false
		settleInteraction()
		if (!isReady || defaultScale <= 0f) return
		val center = defaultCenter ?: return
		if (defaultMaxScale > 0f) {
			maxScale = defaultMaxScale
		}
		panLimit = PAN_LIMIT_INSIDE
		applyDefaultCamera(defaultScale, center)
	}

	/** Restores the exact fit-screen camera and tells the panel guide that full-page mode is active. */
	fun exitPanelModeToDefaultViewport() {
		resetToDefaultViewport()
		onPanelModeExit?.invoke()
	}

	/** Records the panel camera immediately; SSIV applies it on the next draw. */
	fun setPanelCamera(scale: Float, center: PointF) {
		if (scale <= 0f) return
		val boundedScale = boundScale(scale)
		hasPendingCamera = true
		cameraRequestVersion++
		cameraScale = boundedScale
		cameraCenter = PointF(center)
		setScaleAndCenter(boundedScale, PointF(center))
	}

	fun currentCameraScale(): Float {
		return when {
			hasPendingCamera && cameraScale > 0f -> cameraScale
			scale > 0f -> scale
			else -> defaultScale
		}
	}

	fun currentCameraCenter(): PointF? {
		return if (hasPendingCamera) cameraCenter?.let(::PointF) else getCenter()?.let(::PointF)
	}

	fun defaultCameraScale(): Float = defaultScale

	fun defaultCameraCenter(): PointF? = defaultCenter?.let(::PointF)

	fun isZoomedForDoubleTap(): Boolean = guidedPanelActive || isZoomed()

	/**
	 * Cancels an active pan, drag, fling, quick-scale or SSIV animation and freezes the camera that
	 * is currently on screen. The shared panel/zoom animator can then interpolate from it without
	 * an old queued SSIV camera update fighting the animation.
	 */
	fun settleAndLockViewportForGuidedZoomOut() {
		settleInteraction()
		if (isReady) {
			val liveScale = scale.takeIf { it > 0f } ?: cameraScale
			val liveCenter = getCenter()?.let(::PointF) ?: cameraCenter
			if (liveScale > 0f && liveCenter != null) {
				pendingScaleField?.set(this, null)
				pendingCenterField?.set(this, null)
				hasPendingCamera = false
				cameraScale = liveScale
				cameraCenter = PointF(liveCenter)
				lastObservedScale = liveScale
			}
		}
		guidedTransitionRunning = true
		pendingDoubleTapZoomOut = false
		releaseTouchInterception()
	}

	fun isAtDefaultViewportScale(): Boolean = isAtDefaultScale()

	/** Feeds the reader's double-tap handler so only a zoom-out arms the exit. */
	fun onReaderDoubleTap() {
		if (!isReady || !isZoomEnabled || scale <= 0f) {
			pendingDoubleTapZoomOut = false
			return
		}
		if (!guidedPanelActive && !guidedTransitionRunning && isAtDefaultScale()) {
			// From an unzoomed full-page viewport, leave SSIV's own quick-scale state untouched:
			// a plain second tap zooms in on tap-up, while double-tap-and-drag keeps scaling.
			pendingDoubleTapZoomOut = false
			return
		}
		// SSIV cancels a running fling or interruptible animation itself on the incoming DOWN,
		// notifying animation listeners, and blocks input during non-interruptible zooms.
		settleInteraction(cancelAnimation = false)
		val targetZoom = doubleTapZoomScale.coerceAtMost(maxScale)
		val zoomIn = scale <= targetZoom * 0.9f || abs(scale - libraryMinScale) <= SCALE_EPSILON
		pendingDoubleTapZoomOut = !zoomIn
	}

	fun beginGuidedTransition() {
		guidedTransitionRunning = true
		// A panel camera move supersedes any double-tap zoom that never started.
		pendingDoubleTapZoomOut = false
		settleInteraction()
	}

	fun endGuidedTransition(keepPanelViewport: Boolean) {
		guidedTransitionRunning = false
		guidedPanelActive = keepPanelViewport
		if (!keepPanelViewport) {
			pendingDoubleTapZoomOut = false
			releaseTouchInterception()
			if (isAtDefaultScale()) normalizeDefaultViewport()
		}
	}

	override fun onScaleChanged(view: SubsamplingScaleImageView, newScale: Float, origin: Int) {
		val previousScale = lastObservedScale
		if (origin == ORIGIN_TOUCH) {
			// A touch supersedes a camera request that SSIV has not applied yet.
			supersedePendingCamera(newScale, getCenter())
		}
		recordActualCamera(newScale)
		if (defaultScale <= 0f) return
		val threshold = defaultScale + SCALE_EPSILON
		val reachedDefault = newScale <= threshold
		when (origin) {
			ORIGIN_DOUBLE_TAP_ZOOM -> {
				if (newScale > previousScale) {
					pendingDoubleTapZoomOut = false
				} else if (reachedDefault && newScale < previousScale) {
					exitPanelModeToDefaultViewport()
				}
			}

			ORIGIN_TOUCH -> {
				if (reachedDefault && newScale < previousScale) {
					exitPanelModeToDefaultViewport()
				} else {
					pendingDoubleTapZoomOut = false
				}
			}

			else -> pendingDoubleTapZoomOut = false
		}
	}

	override fun onCenterChanged(view: SubsamplingScaleImageView, newCenter: PointF, origin: Int) {
		if (origin == ORIGIN_TOUCH) {
			supersedePendingCamera(scale, newCenter)
			pendingDoubleTapZoomOut = false
		}
		if (!hasPendingCamera) {
			val actualScale = scale
			if (actualScale > 0f) {
				cameraScale = actualScale
				lastObservedScale = actualScale
			}
			cameraCenter = PointF(newCenter)
		}
	}

	override fun onTouchEvent(event: MotionEvent): Boolean {
		if (event.actionMasked == MotionEvent.ACTION_DOWN) {
			finishDoubleTapZoomAnimationForTouch()
		}
		if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
			// A cancelled quick-scale gesture never starts the predicted double-tap zoom.
			pendingDoubleTapZoomOut = false
		}
		val handled = super.onTouchEvent(event)
		if (
			event.actionMasked == MotionEvent.ACTION_MOVE &&
			event.pointerCount >= 2 &&
			guidedPanelActive &&
			isAtDefaultScale()
		) {
			// A pinch that ends at the default scale without changing it (for example, when
			// already resting there) must still leave panel mode.
			exitPanelModeToDefaultViewport()
		} else if (!guidedPanelActive && !guidedTransitionRunning && isAtDefaultScale()) {
			// SSIV re-enables interception on every DOWN; at the default viewport the pager
			// must be able to take over again immediately.
			releaseTouchInterception()
		}
		return handled
	}

	override fun onDraw(canvas: Canvas) {
		val versionBeforeDraw = cameraRequestVersion
		super.onDraw(canvas)
		val actualScale = scale
		val actualCenter = getCenter()
		if (isReady && actualScale > 0f && actualCenter != null) {
			if (hasPendingCamera) {
				// preDraw applies a pending camera only after checkReady succeeds.
				// Keep the request until the rendered camera actually matches it.
				if (cameraRequestVersion == versionBeforeDraw) {
					val requestCenter = cameraCenter ?: actualCenter
					val expected = expectedCamera(cameraScale, requestCenter, panLimit)
					if (expected != null && cameraMatches(expected, actualScale, actualCenter)) {
						hasPendingCamera = false
						cameraScale = actualScale
						cameraCenter = PointF(actualCenter)
						lastObservedScale = actualScale
					}
				}
			} else {
				cameraScale = actualScale
				cameraCenter = PointF(actualCenter)
				lastObservedScale = actualScale
			}
		}
		// Immediate or animation-disabled double-tap zooms do not emit scale callbacks.
		if (pendingDoubleTapZoomOut && isAtDefaultScale() && !handlingPanelExit) {
			handlingPanelExit = true
			try {
				exitPanelModeToDefaultViewport()
			} finally {
				handlingPanelExit = false
			}
		}
		if (!guidedTransitionRunning && !guidedPanelActive && !hasPendingCamera && isAtDefaultScale()) {
			normalizeDefaultViewport()
		}
	}

	override fun canScrollHorizontally(direction: Int): Boolean {
		if (!isReady || !isPanEnabled || minScale <= 0f || !isZoomed()) {
			if (!guidedTransitionRunning && !guidedPanelActive && isAtDefaultScale()) {
				normalizeDefaultViewport()
			}
			return false
		}
		val topLeft = sourceToViewCoord(0f, 0f) ?: return false
		val topRight = sourceToViewCoord(sWidth.toFloat(), 0f) ?: return false
		val bottomLeft = sourceToViewCoord(0f, sHeight.toFloat()) ?: return false
		val bottomRight = sourceToViewCoord(sWidth.toFloat(), sHeight.toFloat()) ?: return false
		val imageLeft = minOf(topLeft.x, topRight.x, bottomLeft.x, bottomRight.x)
		val imageRight = maxOf(topLeft.x, topRight.x, bottomLeft.x, bottomRight.x)
		val edgeTolerance = resources.displayMetrics.density
		return when {
			direction < 0 -> imageLeft < -edgeTolerance
			direction > 0 -> imageRight > width + edgeTolerance
			else -> false
		}
	}

	override fun recycle() {
		guidedTransitionRunning = false
		guidedPanelActive = false
		pendingDoubleTapZoomOut = false
		handlingPanelExit = false
		hasPendingCamera = false
		cameraScale = 0f
		cameraCenter = null
		defaultScale = 0f
		defaultCenter = null
		defaultMaxScale = 0f
		lastObservedScale = 0f
		onPanelModeExit = null
		super.recycle()
	}

	private fun applyDefaultCamera(scale: Float, center: PointF) {
		val boundedScale = boundScale(scale)
		val expected = expectedCamera(boundedScale, center, PAN_LIMIT_INSIDE)
		val targetScale = expected?.first ?: boundedScale
		val targetCenter = expected?.second ?: PointF(center)
		hasPendingCamera = true
		cameraRequestVersion++
		cameraScale = targetScale
		cameraCenter = PointF(targetCenter)
		setScaleAndCenter(targetScale, PointF(targetCenter))
		invalidate()
	}

	private fun recordActualCamera(newScale: Float, newCenter: PointF? = getCenter()) {
		hasPendingCamera = false
		if (newScale > 0f) {
			cameraScale = newScale
			lastObservedScale = newScale
		}
		newCenter?.let { cameraCenter = PointF(it) }
	}

	/** Mirrors SSIV's private `_minScale`, which its double-tap handler compares literally. */
	private val libraryMinScale: Float
		get() {
			val field = minScaleField ?: return minScale
			return try {
				field.getFloat(this)
			} catch (_: Exception) {
				minScale
			}
		}

	/** Replaces a not-yet-applied camera request with the camera the user just produced. */
	private fun supersedePendingCamera(scale: Float, center: PointF?) {
		if (!hasPendingCamera || scale <= 0f || center == null) return
		setScaleAndCenter(scale, PointF(center))
	}

	private fun boundScale(scale: Float): Float {
		if (!isReady) return scale
		val min = minScale
		val max = maxScale
		return when {
			max > 0f && min > 0f -> minOf(max, maxOf(min, scale))
			max > 0f -> minOf(max, scale)
			min > 0f -> maxOf(min, scale)
			else -> scale
		}
	}

	/**
	 * SSIV ignores every touch while a non-interruptible double-tap animation runs. A gesture that
	 * starts during that animation therefore loses its first tap (or only its second one), which
	 * desynchronizes SSIV's detector from the reader's tap detector across later double taps.
	 * Finish the old zoom when the next gesture starts so every touch reaches SSIV normally.
	 */
	private fun finishDoubleTapZoomAnimationForTouch() {
		if (guidedPanelActive || guidedTransitionRunning) return
		val animation = animField?.get(this) ?: return
		val origin = animOriginField?.let { runCatching { it.getInt(animation) }.getOrNull() } ?: return
		if (origin != ORIGIN_DOUBLE_TAP_ZOOM) return
		val targetScale = animScaleEndField?.let {
			runCatching { it.getFloat(animation) }.getOrNull()
		} ?: return
		val targetCenter = animCenterEndField?.let {
			runCatching { it.get(animation) as? PointF }.getOrNull()
		} ?: return
		val isZoomOutToDefault = targetScale <= defaultScale + SCALE_EPSILON && targetScale < scale
		if (isZoomOutToDefault) {
			exitPanelModeToDefaultViewport()
		} else {
			settleInteraction()
			pendingDoubleTapZoomOut = false
			val boundedScale = boundScale(targetScale)
			hasPendingCamera = true
			cameraRequestVersion++
			cameraScale = boundedScale
			cameraCenter = PointF(targetCenter)
			setScaleAndCenter(boundedScale, PointF(targetCenter))
		}
		applyPendingCameraImmediately()
	}

	private fun applyPendingCameraImmediately() {
		val method = preDrawMethod ?: return
		runCatching { method.invoke(this) }
		if (pendingScaleField?.get(this) != null) return
		val actualScale = scale
		val actualCenter = getCenter()
		if (isReady && actualScale > 0f && actualCenter != null) {
			recordActualCamera(actualScale, actualCenter)
		}
	}

	private fun settleInteraction(cancelAnimation: Boolean = true) {
		if (cancelAnimation) {
			animField?.set(this, null)
		}
		isPanningField?.setBoolean(this, false)
		isZoomingField?.setBoolean(this, false)
		isQuickScalingField?.setBoolean(this, false)
		quickScaleMovedField?.setBoolean(this, false)
		vDistStartField?.setFloat(this, 0f)
		scaleStartField?.setFloat(this, 0f)
		vTranslateStartField?.set(this, null)
		vTranslateBeforeField?.set(this, null)
		vCenterStartField?.set(this, null)
		quickScaleVStartField?.set(this, null)
		quickScaleSCenterField?.set(this, null)
		quickScaleVLastPointField?.set(this, null)
		quickScaleLastDistanceField?.setFloat(this, 0f)
		val delegate = touchEventDelegateField?.get(this)
		if (delegate != null) {
			runCatching {
				touchHandlerField?.get(delegate)?.let { handler ->
					(handler as? Handler)?.removeCallbacksAndMessages(null)
				}
			}
			runCatching {
				delegate.javaClass.getDeclaredMethod("reset").apply { isAccessible = true }.invoke(delegate)
			}
		}
		releaseTouchInterception()
	}

	private fun releaseTouchInterception() {
		// SubsamplingScaleImageView declares an internal helper with the same name,
		// so release through ViewParent directly and let the scroll container intercept again.
		parent?.requestDisallowInterceptTouchEvent(false)
	}

	fun isZoomed(): Boolean {
		val baseline = if (defaultScale > 0f) defaultScale else minScale
		return baseline > 0f && scale > baseline + SCALE_EPSILON
	}

	private fun isAtDefaultScale(): Boolean =
		isReady && defaultScale > 0f && scale <= defaultScale + SCALE_EPSILON

	/**
	 * True while SSIV is animating or the user is still dragging/pinching. In that state the live
	 * camera can briefly sit within the default-scale epsilon while its center is already moving;
	 * normalizing it would cancel the gesture or the tap-up double-tap zoom animation.
	 */
	private fun hasActiveLibraryInteraction(): Boolean =
		animField?.get(this) != null ||
			isQuickScalingField?.getBoolean(this) == true ||
			isZoomingField?.getBoolean(this) == true ||
			isPanningField?.getBoolean(this) == true

	private fun normalizeDefaultViewport() {
		if (!isAtDefaultScale() || hasActiveLibraryInteraction()) return
		val expected = expectedDefaultCamera() ?: return
		val currentCenter = getCenter() ?: return
		if (
			cameraMatches(expected, scale, currentCenter) &&
			(defaultMaxScale <= 0f || maxScale == defaultMaxScale) &&
			panLimit == PAN_LIMIT_INSIDE
		) {
			return
		}
		resetToDefaultViewport()
	}

	private fun expectedDefaultCamera(): Pair<Float, PointF>? {
		if (defaultScale <= 0f) return null
		val center = defaultCenter ?: return null
		return expectedCamera(defaultScale, center, PAN_LIMIT_INSIDE)
	}

	/**
	 * Models the camera that SSIV's pending preDraw plus fitToBounds produces:
	 * the requested scale/center, clamped by the current pan limit and padding.
	 */
	private fun expectedCamera(
		requestScale: Float,
		requestCenter: PointF,
		panLimit: Int,
	): Pair<Float, PointF>? {
		if (!isReady || width <= 0 || height <= 0) return null
		val sideways = orientation == ORIENTATION_90 || orientation == ORIENTATION_270
		val shownWidth = (if (sideways) sHeight else sWidth).toFloat()
		val shownHeight = (if (sideways) sWidth else sHeight).toFloat()
		if (shownWidth <= 0f || shownHeight <= 0f) return null
		val scale = boundScale(requestScale)
		if (scale <= 0f) return null
		val scaleWidth = scale * shownWidth
		val scaleHeight = scale * shownHeight
		var translateX = width / 2f - requestScale * requestCenter.x
		var translateY = height / 2f - requestScale * requestCenter.y
		when (panLimit) {
			PAN_LIMIT_CENTER -> {
				translateX = translateX
					.coerceAtLeast(width / 2f - scaleWidth)
					.coerceAtMost(width / 2f)
				translateY = translateY
					.coerceAtLeast(height / 2f - scaleHeight)
					.coerceAtMost(height / 2f)
			}

			PAN_LIMIT_OUTSIDE -> {
				translateX = translateX
					.coerceAtLeast(-scaleWidth)
					.coerceAtMost(width.toFloat())
				translateY = translateY
					.coerceAtLeast(-scaleHeight)
					.coerceAtMost(height.toFloat())
			}

			else -> {
				val xPaddingRatio = if (paddingLeft > 0 || paddingRight > 0) {
					paddingLeft / (paddingLeft + paddingRight).toFloat()
				} else {
					0.5f
				}
				val yPaddingRatio = if (paddingTop > 0 || paddingBottom > 0) {
					paddingTop / (paddingTop + paddingBottom).toFloat()
				} else {
					0.5f
				}
				val maxTranslateX = ((width - scaleWidth) * xPaddingRatio).coerceAtLeast(0f)
				val maxTranslateY = ((height - scaleHeight) * yPaddingRatio).coerceAtLeast(0f)
				translateX = translateX
					.coerceAtLeast(width - scaleWidth)
					.coerceAtMost(maxTranslateX)
					.coerceAtLeast(-scaleWidth)
					.coerceAtMost(width.toFloat())
				translateY = translateY
					.coerceAtLeast(height - scaleHeight)
					.coerceAtMost(maxTranslateY)
					.coerceAtLeast(-scaleHeight)
					.coerceAtMost(height.toFloat())
			}
		}
		val actualCenter = PointF(
			(width / 2f - translateX) / scale,
			(height / 2f - translateY) / scale,
		)
		return scale to actualCenter
	}

	private fun field(name: String): Field? = try {
		SubsamplingScaleImageView::class.java.getDeclaredField(name).apply { isAccessible = true }
	} catch (_: Exception) {
		null
	}

	private fun cameraMatches(
		expected: Pair<Float, PointF>,
		actualScale: Float,
		actualCenter: PointF,
	): Boolean {
		val expectedScale = expected.first
		val expectedCenter = expected.second
		val scaleTolerance = maxOf(CAMERA_SCALE_EPSILON, expectedScale * 1e-4f)
		return abs(actualScale - expectedScale) <= scaleTolerance &&
			abs(actualCenter.x - expectedCenter.x) <= CENTER_EPSILON &&
			abs(actualCenter.y - expectedCenter.y) <= CENTER_EPSILON
	}

	private companion object {
		const val SCALE_EPSILON = 0.01f
		const val CENTER_EPSILON = 0.01f
		const val CAMERA_SCALE_EPSILON = 0.0005f
	}
}
