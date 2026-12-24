package org.koitharu.kotatsu.reader.ui.pager

import org.koitharu.kotatsu.reader.detection.Panel

internal data class PanelSourcePoint(val x: Float, val y: Float)

internal data class PanelViewTransform(val scale: Float, val translationX: Float, val translationY: Float)

/**
 * Scale that fits a normalized panel into the real measured view dimensions, leaving a small fill
 * margin. The fit is never clamped down to the page's resting/default scale: every panel keeps its
 * own zoom target, including on near-square portrait or landscape viewports.
 */
internal fun panelTargetScale(
	panel: Panel,
	sourceWidth: Float,
	sourceHeight: Float,
	viewWidth: Float,
	viewHeight: Float,
	minScale: Float = 0f,
	fill: Float = 0.98f,
	epsilon: Float = 0.01f,
): Float {
	if (sourceWidth <= 0f || sourceHeight <= 0f || viewWidth <= 0f || viewHeight <= 0f) return minScale
	val panelWidth = panel.width * sourceWidth
	val panelHeight = panel.height * sourceHeight
	if (panelWidth <= epsilon || panelHeight <= epsilon) return minScale
	val fit = minOf(
		viewWidth * fill / panelWidth,
		viewHeight * fill / panelHeight,
	)
	return maxOf(minScale, fit)
}

internal fun centerPanelInViewport(
	panelCenter: PanelSourcePoint,
	imageCenter: PanelSourcePoint,
	viewportCenter: PanelSourcePoint,
	scaleRatio: Float,
): PanelSourcePoint = PanelSourcePoint(
	panelCenter.x - (viewportCenter.x - imageCenter.x) * scaleRatio,
	panelCenter.y - (viewportCenter.y - imageCenter.y) * scaleRatio,
)

internal fun panelViewTransform(
	currentScale: Float,
	targetScale: Float,
	currentCenter: PanelSourcePoint,
	pivot: PanelSourcePoint,
): PanelViewTransform {
	require(currentScale > 0f)
	val scale = targetScale / currentScale
	return PanelViewTransform(
		scale = scale,
		translationX = pivot.x - (pivot.x + (currentCenter.x - pivot.x) * scale),
		translationY = pivot.y - (pivot.y + (currentCenter.y - pivot.y) * scale),
	)
}
