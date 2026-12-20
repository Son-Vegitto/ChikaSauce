package org.koitharu.kotatsu.reader.ui.pager.standard

import android.content.Context
import android.graphics.Canvas
import android.graphics.PointF
import android.util.AttributeSet
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import kotlin.math.abs

class ReaderPageImageView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
) : SubsamplingScaleImageView(context, attrs) {

	private var defaultScale = 0f
	private var defaultCenter: PointF? = null
	private var defaultMaxScale = 0f
	private var defaultPanLimit = PAN_LIMIT_INSIDE
	private var guidedTransitionRunning = false
	private var guidedPanelActive = false

	fun setDefaultViewport(scale: Float, center: PointF) {
		if (scale <= 0f) return
		guidedTransitionRunning = false
		guidedPanelActive = false
		defaultScale = scale
		defaultCenter = PointF(center)
		defaultMaxScale = maxScale
		defaultPanLimit = panLimit
	}

	fun updateDefaultScaleAndCenter(scale: Float, center: PointF) {
		if (scale <= 0f) return
		defaultScale = scale
		defaultCenter = PointF(center)
	}

	fun resetToDefaultViewport() {
		guidedTransitionRunning = false
		guidedPanelActive = false
		if (!isReady || defaultScale <= 0f) return
		val center = defaultCenter ?: return
		maxScale = defaultMaxScale
		panLimit = defaultPanLimit
		setScaleAndCenter(defaultScale, center)
	}

	fun beginGuidedTransition() {
		guidedTransitionRunning = true
	}

	fun endGuidedTransition(keepPanelViewport: Boolean) {
		guidedTransitionRunning = false
		guidedPanelActive = keepPanelViewport
		if (!keepPanelViewport && isAtDefaultScale()) normalizeDefaultViewport()
	}

	override fun onDraw(canvas: Canvas) {
		super.onDraw(canvas)
		if (!guidedTransitionRunning && !guidedPanelActive && isAtOrBelowDefaultScale()) {
			normalizeDefaultViewport()
		}
	}

	override fun canScrollHorizontally(direction: Int): Boolean {
		if (!isReady || !isPanEnabled || minScale <= 0f || !isZoomed()) {
			if (!guidedTransitionRunning && !guidedPanelActive && isAtOrBelowDefaultScale()) {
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

	private fun isZoomed(): Boolean {
		val baseline = if (defaultScale > 0f) defaultScale else minScale
		return baseline > 0f && scale > baseline + SCALE_EPSILON
	}

	private fun isAtDefaultScale(): Boolean =
		isReady && defaultScale > 0f && scale <= defaultScale + SCALE_EPSILON

	private fun isAtOrBelowDefaultScale(): Boolean =
		isReady && defaultScale > 0f && scale <= defaultScale

	private fun normalizeDefaultViewport() {
		if (!isAtDefaultScale()) return
		val center = defaultCenter ?: return
		val currentCenter = getCenter() ?: return
		if (
			scale == defaultScale &&
			maxScale == defaultMaxScale &&
			panLimit == defaultPanLimit &&
			abs(currentCenter.x - center.x) <= CENTER_EPSILON &&
			abs(currentCenter.y - center.y) <= CENTER_EPSILON
		) {
			return
		}
		resetToDefaultViewport()
	}

	private companion object {
		const val SCALE_EPSILON = 0.01f
		const val CENTER_EPSILON = 0.01f
	}
}
