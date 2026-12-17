package org.koitharu.kotatsu.reader.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.reader.domain.TapGridArea
import org.koitharu.kotatsu.reader.domain.panelStepDelta

class PanelPipelineTest {

	@Test
	fun `empty detections leave page navigation to the reader`() {
		val result = PanelPipeline.zoomRegions(
			panels = emptyList(),
			bubbles = emptyList(),
			pageW = 800,
			pageH = 1200,
			rightToLeft = true,
		)

		assertTrue(result.isEmpty())
	}

	@Test
	fun `panel tap direction follows manga and comic reading order`() {
		assertEquals(1, TapGridArea.CENTER_LEFT.panelStepDelta(rightToLeft = true))
		assertEquals(-1, TapGridArea.CENTER_RIGHT.panelStepDelta(rightToLeft = true))
		assertEquals(-1, TapGridArea.CENTER_LEFT.panelStepDelta(rightToLeft = false))
		assertEquals(1, TapGridArea.CENTER_RIGHT.panelStepDelta(rightToLeft = false))
	}
}
