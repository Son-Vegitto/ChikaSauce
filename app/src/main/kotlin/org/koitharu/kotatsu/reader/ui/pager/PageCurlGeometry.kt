package org.koitharu.kotatsu.reader.ui.pager

import kotlin.math.PI
import kotlin.math.sin

/**
 * Single-page cylindrical curl geometry adapted from Leaf Reader's `computeSinglePageCurlX`.
 *
 * Coordinates are relative to the page's left edge. The hidden face is collapsed at the
 * cylinder horizon so the two faces do not fold over each other.
 */
internal fun computeSinglePageCurlX(
	u: Float,
	width: Float,
	progress: Float,
	fromRight: Boolean,
	back: Boolean,
): Float {
	val w = width.coerceAtLeast(0f)
	val radius = (w * 0.30f).coerceAtLeast(1f)
	val fold = w - (w + radius) * progress.coerceIn(0f, 1f)
	val distance = (if (fromRight) u else 1f - u) * w
	val horizon = PI.toFloat() / 2f
	val x = if (!back && distance <= fold) {
		distance
	} else {
		val angle = (distance - fold) / radius
		val theta = if (back) angle.coerceIn(horizon, PI.toFloat()) else angle.coerceAtMost(horizon)
		fold + radius * sin(theta)
	}.coerceIn(0f, w)
	return if (fromRight) x else w - x
}

/**
 * Normalized curl progress for a horizontal drag. [forward] is the reading direction (next page),
 * so the gesture follows left-to-right reading on LTR and right-to-left reading on RTL pages.
 */
internal fun pageCurlDragProgress(
	dragX: Float,
	width: Float,
	rightToLeft: Boolean,
	forward: Boolean,
): Float {
	if (width <= 0f) return 0f
	val towardsForward = if (rightToLeft) dragX else -dragX
	val raw = if (forward) towardsForward else -towardsForward
	return (raw / width).coerceIn(0f, 1f)
}

/** Signed drag velocity in the direction of the active turn, used by the release threshold. */
internal fun pageCurlTurnVelocity(
	velocityX: Float,
	rightToLeft: Boolean,
	forward: Boolean,
): Float {
	val towardsForward = if (rightToLeft) velocityX else -velocityX
	return if (forward) towardsForward else -towardsForward
}

/** Whether releasing at [progress] should complete the turn instead of snapping back. */
internal fun shouldCompletePageCurl(
	progress: Float,
	velocityInTurnDirection: Float,
): Boolean = (progress > 0.35f || velocityInTurnDirection > 700f) && velocityInTurnDirection > -600f
