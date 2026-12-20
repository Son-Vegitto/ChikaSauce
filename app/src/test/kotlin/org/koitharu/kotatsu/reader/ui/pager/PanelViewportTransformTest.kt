package org.koitharu.kotatsu.reader.ui.pager

import org.junit.Assert.assertEquals
import org.junit.Test

class PanelViewportTransformTest {

	@Test
	fun `panel center is adjusted for viewport offset at target scale`() {
		assertEquals(
			PanelSourcePoint(550f, 650f),
			centerPanelInViewport(
				panelCenter = PanelSourcePoint(500f, 700f),
				imageCenter = PanelSourcePoint(800f, 800f),
				viewportCenter = PanelSourcePoint(700f, 900f),
				scaleRatio = 0.5f,
			),
		)
	}

	@Test
	fun `compositor transform maps target camera center to the view pivot`() {
		assertEquals(
			PanelViewTransform(2f, 60f, 60f),
			panelViewTransform(
				currentScale = 1f,
				targetScale = 2f,
				currentCenter = PanelSourcePoint(20f, 30f),
				pivot = PanelSourcePoint(50f, 60f),
			),
		)
	}

	@Test
	fun `compositor transform also maps zoomed camera back to overview`() {
		assertEquals(
			PanelViewTransform(0.5f, -15f, -20f),
			panelViewTransform(
				currentScale = 2f,
				targetScale = 1f,
				currentCenter = PanelSourcePoint(80f, 100f),
				pivot = PanelSourcePoint(50f, 60f),
			),
		)
	}
}
