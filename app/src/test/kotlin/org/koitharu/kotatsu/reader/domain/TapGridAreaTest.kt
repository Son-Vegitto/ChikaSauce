package org.koitharu.kotatsu.reader.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TapGridAreaTest {

	@Test
	fun `panel side taps follow the reading direction`() {
		for (area in listOf(TapGridArea.TOP_LEFT, TapGridArea.CENTER_LEFT, TapGridArea.BOTTOM_LEFT)) {
			assertEquals(1, area.panelStepDelta(rightToLeft = false))
			assertEquals(-1, area.panelStepDelta(rightToLeft = true))
		}
		for (area in listOf(TapGridArea.TOP_RIGHT, TapGridArea.CENTER_RIGHT, TapGridArea.BOTTOM_RIGHT)) {
			assertEquals(-1, area.panelStepDelta(rightToLeft = false))
			assertEquals(1, area.panelStepDelta(rightToLeft = true))
		}
		for (area in listOf(TapGridArea.TOP_CENTER, TapGridArea.CENTER, TapGridArea.BOTTOM_CENTER)) {
			assertNull(area.panelStepDelta(rightToLeft = false))
			assertNull(area.panelStepDelta(rightToLeft = true))
		}
	}
}
