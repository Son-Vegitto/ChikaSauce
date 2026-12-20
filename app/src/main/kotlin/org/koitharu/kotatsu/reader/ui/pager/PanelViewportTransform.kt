package org.koitharu.kotatsu.reader.ui.pager

internal data class PanelSourcePoint(val x: Float, val y: Float)

internal fun centerPanelInViewport(
	panelCenter: PanelSourcePoint,
	imageCenter: PanelSourcePoint,
	viewportCenter: PanelSourcePoint,
	scaleRatio: Float,
): PanelSourcePoint = PanelSourcePoint(
	panelCenter.x - (viewportCenter.x - imageCenter.x) * scaleRatio,
	panelCenter.y - (viewportCenter.y - imageCenter.y) * scaleRatio,
)

internal fun reversePanelCameraProgress(
	progress: Float,
	forwardInterpolation: (Float) -> Float,
): Float = 1f - forwardInterpolation(1f - progress)
