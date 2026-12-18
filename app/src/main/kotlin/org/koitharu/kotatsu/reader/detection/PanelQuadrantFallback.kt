package org.koitharu.kotatsu.reader.detection

private const val FULL_PAGE_PANEL_AREA = 0.90f

internal fun hasSingleFullPagePanel(panels: List<Panel>): Boolean =
	panels.singleOrNull()?.area?.let { it >= FULL_PAGE_PANEL_AREA } == true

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
