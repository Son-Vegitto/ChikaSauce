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
}
