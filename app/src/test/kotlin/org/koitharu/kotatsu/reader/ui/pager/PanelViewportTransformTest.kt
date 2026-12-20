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
	fun `zoom-out progress reverses the zoom-in interpolation`() {
		assertEquals(0f, reversePanelCameraProgress(0f) { it * it }, 0.0001f)
		assertEquals(0.36f, reversePanelCameraProgress(0.2f) { it * it }, 0.0001f)
		assertEquals(1f, reversePanelCameraProgress(1f) { it * it }, 0.0001f)
	}
}
