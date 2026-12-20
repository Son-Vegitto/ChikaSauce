package org.koitharu.kotatsu.reader.ui.pager

internal data class PanelSourcePoint(val x: Float, val y: Float)

internal data class PanelViewTransform(val scale: Float, val translationX: Float, val translationY: Float)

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
