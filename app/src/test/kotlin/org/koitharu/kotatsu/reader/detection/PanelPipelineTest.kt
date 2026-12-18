package org.koitharu.kotatsu.reader.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.reader.domain.TapGridArea
import org.koitharu.kotatsu.reader.domain.navigationDelta

class PanelPipelineTest {

	@Test
	fun `empty detections use Chika whole-page fallback planning`() {
		val result = PanelPipeline.zoomRegions(
			panels = emptyList(),
			bubbles = emptyList(),
			pageW = 800,
			pageH = 1200,
			rightToLeft = true,
		)

		assertTrue(result.size >= 2)
	}

	@Test
	fun `right side advances and left side goes back in either reading direction`() {
		assertEquals(-1, TapGridArea.CENTER_LEFT.navigationDelta())
		assertEquals(1, TapGridArea.CENTER_RIGHT.navigationDelta())
	}
}
