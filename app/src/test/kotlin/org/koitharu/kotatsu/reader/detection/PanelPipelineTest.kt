package org.koitharu.kotatsu.reader.detection

import org.junit.Assert.assertTrue
import org.junit.Test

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
}
