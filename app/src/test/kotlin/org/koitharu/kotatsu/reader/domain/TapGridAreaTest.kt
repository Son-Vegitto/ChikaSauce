package org.koitharu.kotatsu.reader.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TapGridAreaTest {

	@Test
	fun `side taps use right-forward navigation independent of reading direction`() {
		for (area in listOf(TapGridArea.TOP_LEFT, TapGridArea.CENTER_LEFT, TapGridArea.BOTTOM_LEFT)) {
			assertEquals(-1, area.navigationDelta())
		}
		for (area in listOf(TapGridArea.TOP_RIGHT, TapGridArea.CENTER_RIGHT, TapGridArea.BOTTOM_RIGHT)) {
			assertEquals(1, area.navigationDelta())
		}
		for (area in listOf(TapGridArea.TOP_CENTER, TapGridArea.CENTER, TapGridArea.BOTTOM_CENTER)) {
			assertNull(area.navigationDelta())
		}
	}

	@Test
	fun `panel tap progression follows reading direction`() {
		assertEquals(1, TapGridArea.CENTER_RIGHT.panelNavigationDelta(isRightToLeft = false))
		assertEquals(-1, TapGridArea.CENTER_LEFT.panelNavigationDelta(isRightToLeft = false))
		assertEquals(-1, TapGridArea.CENTER_RIGHT.panelNavigationDelta(isRightToLeft = true))
		assertEquals(1, TapGridArea.CENTER_LEFT.panelNavigationDelta(isRightToLeft = true))
		assertNull(TapGridArea.CENTER.panelNavigationDelta(isRightToLeft = true))
	}
}
