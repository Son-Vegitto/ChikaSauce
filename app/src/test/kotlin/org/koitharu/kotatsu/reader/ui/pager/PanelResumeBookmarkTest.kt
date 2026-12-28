package org.koitharu.kotatsu.reader.ui.pager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PanelResumeBookmarkTest {

	/** Mirrors PanelGuide.move: overview resumes directly to the remembered panel without consuming it. */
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
			if (index == 0) {
				val resumed = bookmark.consumeForPageTurn(
					pageKey = PAGE,
					fromOverview = true,
					delta = delta,
					validIndices = valid,
				)
				if (resumed != null) {
					index = resumed
					bookmark.recordActive(PAGE, resumed)
					return resumed
				}
			}
			val lastSlot = valid.last + 1
			val next = index + delta
			return when {
				next < 0 || next > lastSlot -> {
					bookmark.onPanelsCompleted()
					index = 0
					next
				}
				next == 0 || next == lastSlot -> {
					index = next
					next
				}
				else -> {
					index = next
					bookmark.recordActive(PAGE, next)
					next
				}
			}
		}

		companion object {
			const val PAGE = "page-1"
		}
	}

	@Test
	fun `zoom out keeps the last panel and forward or backward page turn resumes it repeatedly`() {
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
			// Resuming keeps the bookmark so another zoom-out resumes from the same/latest panel.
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
			assertEquals(3, bookmark.lastActivePanelIndex)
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
		assertEquals(2, bookmark.lastActivePanelIndex)
	}

	@Test
	fun `repeated zoom-out cycles return to the same panel while normal stepping updates the bookmark`() {
		val simulator = PanelStepSimulator(1..5)

		simulator.enterPanel(2)
		simulator.zoomOutToFullPage()
		assertEquals(2, simulator.step(delta = 1))
		assertEquals(2, simulator.index)
		assertEquals(2, simulator.bookmark.lastActivePanelIndex)

		simulator.zoomOutToFullPage()
		assertEquals(2, simulator.bookmark.lastActivePanelIndex)
		// NEXT_PAGE returns to panel 2 instead of advancing to panel 3.
		assertEquals(2, simulator.step(delta = 1))
		assertEquals(2, simulator.index)
		assertEquals(2, simulator.bookmark.lastActivePanelIndex)

		// While zoomed into panel 2, normal stepping advances and records the new active panel.
		assertEquals(3, simulator.step(delta = 1))
		assertEquals(3, simulator.index)
		assertEquals(3, simulator.bookmark.lastActivePanelIndex)

		simulator.zoomOutToFullPage()
		assertEquals(3, simulator.step(delta = 1))
		assertEquals(3, simulator.index)
		assertEquals(3, simulator.bookmark.lastActivePanelIndex)
	}

	@Test
	fun `reverse stepping from overview resumes the remembered panel before stepping backward`() {
		val simulator = PanelStepSimulator(1..5)

		simulator.enterPanel(3)
		simulator.zoomOutToFullPage()
		assertEquals(3, simulator.step(delta = -1))
		assertEquals(3, simulator.index)
		assertEquals(3, simulator.bookmark.lastActivePanelIndex)

		assertEquals(2, simulator.step(delta = -1))
		assertEquals(2, simulator.index)
		assertEquals(2, simulator.bookmark.lastActivePanelIndex)

		simulator.zoomOutToFullPage()
		assertEquals(2, simulator.step(delta = -1))
		assertEquals(2, simulator.index)
		assertEquals(2, simulator.bookmark.lastActivePanelIndex)
	}

	@Test
	fun `completing the panel sequence keeps the bookmark until leaving the page`() {
		val simulator = PanelStepSimulator(1..5)

		simulator.enterPanel(5)
		simulator.zoomOutToFullPage()
		assertEquals(5, simulator.step(delta = 1))
		// Reaching the completed overview slot is still the same page.
		assertEquals(6, simulator.step(delta = 1))
		assertEquals(5, simulator.bookmark.lastActivePanelIndex)
		// Stepping past the end turns the page.
		assertEquals(7, simulator.step(delta = 1))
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
		assertEquals(2, bookmark.lastActivePanelIndex)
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
