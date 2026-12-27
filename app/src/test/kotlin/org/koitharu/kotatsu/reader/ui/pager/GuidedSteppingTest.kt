package org.koitharu.kotatsu.reader.ui.pager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidedSteppingTest {

	@Test
	fun `empty stops turn the page on the second forward tap`() {
		assertEquals(2, forwardTapsToPageTurn(0))
		assertTrue(collapsesToTwoTapPageTurn(0))
	}

	@Test
	fun `all no-op panel stops still collapse to a two-tap page turn`() {
		assertEquals(2, forwardTapsToPageTurn(4) { true })
		assertTrue(collapsesToTwoTapPageTurn(1) { true })
		assertTrue(collapsesToTwoTapPageTurn(4) { true })
	}

	@Test
	fun `one actionable stop keeps the overview completion slot before turning`() {
		assertEquals(3, forwardTapsToPageTurn(1))
		assertFalse(collapsesToTwoTapPageTurn(1))
	}

	@Test
	fun `usable stops step before the page completes and turns`() {
		assertEquals(4, forwardTapsToPageTurn(2))
		assertEquals(6, forwardTapsToPageTurn(4))
		assertFalse(collapsesToTwoTapPageTurn(2))
		assertFalse(collapsesToTwoTapPageTurn(4))
	}

	@Test
	fun `mixed no-op stops only collapse when no actionable stop remains`() {
		// Two stops: first is a no-op, second is actionable -> three forward taps.
		assertEquals(3, forwardTapsToPageTurn(2) { it == 0 })
		assertFalse(collapsesToTwoTapPageTurn(2) { it == 0 })
		// Three stops: only the middle is actionable -> three forward taps.
		assertEquals(3, forwardTapsToPageTurn(3) { it != 1 })
		assertFalse(collapsesToTwoTapPageTurn(3) { it != 1 })
	}
}
