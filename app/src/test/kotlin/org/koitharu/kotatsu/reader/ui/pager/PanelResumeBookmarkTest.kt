package org.koitharu.kotatsu.reader.ui.pager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PanelResumeBookmarkTest {

	/** Mirrors PanelGuide.move: a stored bookmark is a starting slot, then the step delta applies. */
	private class PanelStepSimulator(private val valid: IntRange) {
		val bookmark = PanelResumeBookmark<String>()
		var index = 0

		fun enterPanel(panel: Int) {
			index = panel
			bookmark.recordActive(PAGE, panel)
		}

		fun zoomOutToFullPage() {
			// Zoom-out resets the viewport slot to overview but must keep the bookmark.
			index = 0
		}

		fun step(delta: Int): Int {
			val resumed = if (index == 0) {
				bookmark.consumeForPageTurn(
					pageKey = PAGE,
					fromOverview = true,
					delta = delta,
					validIndices = valid,
				)
			} else {
				null
			}
			val next = (resumed ?: index) + delta
			index = if (next in valid) next else 0
			if (next in valid) bookmark.recordActive(PAGE, next)
			return next
		}

		companion object {
			const val PAGE = "page-1"
		}
	}

	@Test
	fun `zoom out keeps the last panel and forward or backward page turn resumes it once`() {
		for (delta in listOf(1, -1)) {
			val bookmark = PanelResumeBookmark<String>()
			bookmark.recordActive("page-1", index = 3)
			// Zooming out to the full-page overview does not clear the bookmark.
			assertEquals(3, bookmark.lastActivePanelIndex)

			assertEquals(
				3,
				bookmark.consumeForPageTurn(
					pageKey = "page-1",
					fromOverview = true,
					delta = delta,
					validIndices = 1..5,
				),
			)
			assertNull(bookmark.lastActivePanelIndex)
			assertNull(
				bookmark.consumeForPageTurn(
					pageKey = "page-1",
					fromOverview = true,
					delta = delta,
					validIndices = 1..5,
				),
			)
		}
	}

	@Test
	fun `bookmark is used only from overview by a single page-turn step`() {
		val bookmark = PanelResumeBookmark<String>()
		bookmark.recordActive("page-1", index = 2)

		assertNull(bookmark.consumeForPageTurn("page-1", fromOverview = false, delta = 1, validIndices = 1..5))
		assertNull(bookmark.consumeForPageTurn("page-1", fromOverview = true, delta = 2, validIndices = 1..5))
		assertEquals(2, bookmark.lastActivePanelIndex)

		assertEquals(2, bookmark.consumeForPageTurn("page-1", fromOverview = true, delta = 1, validIndices = 1..5))
		assertNull(bookmark.lastActivePanelIndex)
	}

	@Test
	fun `panel one zoom out two zoom out three flow advances from the latest panel`() {
		val simulator = PanelStepSimulator(1..5)

		simulator.enterPanel(1)
		simulator.zoomOutToFullPage()
		assertEquals(1, simulator.bookmark.lastActivePanelIndex)

		assertEquals(2, simulator.step(delta = 1))
		assertEquals(2, simulator.index)
		assertEquals(2, simulator.bookmark.lastActivePanelIndex)

		simulator.zoomOutToFullPage()
		assertEquals(2, simulator.bookmark.lastActivePanelIndex)

		assertEquals(3, simulator.step(delta = 1))
		assertEquals(3, simulator.index)
		// Subsequent taps step normally from panel 3 instead of re-consuming an older bookmark.
		assertEquals(4, simulator.step(delta = 1))
	}

	@Test
	fun `reverse stepping from overview advances backward from the latest panel`() {
		val simulator = PanelStepSimulator(1..5)

		simulator.enterPanel(3)
		simulator.zoomOutToFullPage()
		assertEquals(2, simulator.step(delta = -1))
		assertEquals(2, simulator.bookmark.lastActivePanelIndex)

		simulator.zoomOutToFullPage()
		assertEquals(1, simulator.step(delta = -1))
		assertEquals(1, simulator.bookmark.lastActivePanelIndex)
	}

	@Test
	fun `advancing past the final panel clears the consumed bookmark`() {
		val simulator = PanelStepSimulator(1..5)

		simulator.enterPanel(5)
		simulator.zoomOutToFullPage()
		// Resuming from the last panel advances into the completed/page-turn slot.
		assertEquals(6, simulator.step(delta = 1))
		assertNull(simulator.bookmark.lastActivePanelIndex)
	}

	@Test
	fun `page change clears the bookmark`() {
		val bookmark = PanelResumeBookmark<String>()
		bookmark.recordActive("page-1", index = 4)
		// The same page being shown again is not a page change.
		bookmark.onPageShown("page-1")
		assertEquals(4, bookmark.lastActivePanelIndex)

		bookmark.onPageShown("page-2")

		assertNull(bookmark.lastActivePanelIndex)
		assertNull(bookmark.consumeForPageTurn("page-2", fromOverview = true, delta = 1, validIndices = 1..5))
	}

	@Test
	fun `recording an active panel on another page replaces the stale bookmark`() {
		val bookmark = PanelResumeBookmark<String>()
		bookmark.recordActive("page-1", index = 4)
		bookmark.recordActive("page-2", index = 2)

		assertEquals(2, bookmark.consumeForPageTurn("page-2", fromOverview = true, delta = -1, validIndices = 1..5))
		assertNull(bookmark.lastActivePanelIndex)
	}

	@Test
	fun `advancing past the final panel clears the bookmark`() {
		val bookmark = PanelResumeBookmark<String>()
		bookmark.recordActive("page-1", index = 5)

		bookmark.onPanelsCompleted()

		assertNull(bookmark.lastActivePanelIndex)
		assertNull(bookmark.consumeForPageTurn("page-1", fromOverview = true, delta = 1, validIndices = 1..5))
	}

	@Test
	fun `stale bookmark outside the current stops is discarded without resuming`() {
		val bookmark = PanelResumeBookmark<String>()
		bookmark.recordActive("page-1", index = 4)

		assertNull(bookmark.consumeForPageTurn("page-1", fromOverview = true, delta = -1, validIndices = 1..2))
		assertNull(bookmark.lastActivePanelIndex)
	}
}
