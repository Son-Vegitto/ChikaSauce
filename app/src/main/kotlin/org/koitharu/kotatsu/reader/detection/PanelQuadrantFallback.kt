package org.koitharu.kotatsu.reader.detection

private const val FULL_PAGE_PANEL_DIMENSION = 0.90f

/**
 * A single box only counts as a whole-page detection when it covers nearly the full page on both
 * axes. Area alone misclassifies a wide strip on a portrait page or a tall strip on a landscape
 * page as a whole-page result and hides every other panel.
 */
internal fun hasSingleFullPagePanel(panels: List<Panel>): Boolean {
	val panel = panels.singleOrNull() ?: return false
	return panel.width >= FULL_PAGE_PANEL_DIMENSION && panel.height >= FULL_PAGE_PANEL_DIMENSION
}

internal fun needsPanelQuadrantFallback(panels: List<Panel>, hasSpeechBubbles: Boolean): Boolean =
	panels.isEmpty() ||
		hasSingleFullPagePanel(panels) ||
		!hasSpeechBubbles

internal fun panelQuadrants(rightToLeft: Boolean): List<Panel> {
	val topLeft = Panel(0f, 0f, 0.5f, 0.5f)
	val topRight = Panel(0.5f, 0f, 1f, 0.5f)
	val bottomLeft = Panel(0f, 0.5f, 0.5f, 1f)
	val bottomRight = Panel(0.5f, 0.5f, 1f, 1f)
	return if (rightToLeft) {
		listOf(topRight, topLeft, bottomRight, bottomLeft)
	} else {
		listOf(topLeft, topRight, bottomLeft, bottomRight)
	}
}
