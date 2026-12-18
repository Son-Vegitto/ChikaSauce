package org.koitharu.kotatsu.reader.ui.pager.standard

import android.content.Context
import android.util.AttributeSet
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView

class ReaderPageImageView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
) : SubsamplingScaleImageView(context, attrs) {

	override fun canScrollHorizontally(direction: Int): Boolean {
		if (!isReady || !isPanEnabled || minScale <= 0f || scale <= minScale * MIN_PAN_SCALE) {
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

	private companion object {
		const val MIN_PAN_SCALE = 1.02f
	}
}
