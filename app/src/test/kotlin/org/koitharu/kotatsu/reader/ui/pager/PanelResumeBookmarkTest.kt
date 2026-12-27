package org.koitharu.kotatsu.reader.ui.pager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PanelResumeBookmarkTest {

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
	fun `repeated zoom-out and resume cycles keep the latest panel on the same page`() {
		val bookmark = PanelResumeBookmark<String>()
		bookmark.recordActive("page-1", index = 2)
		assertEquals(2, bookmark.consumeForPageTurn("page-1", true, 1, 1..5))
		bookmark.recordActive("page-1", index = 4)

		assertEquals(4, bookmark.consumeForPageTurn("page-1", true, -1, 1..5))
		assertEquals(4, bookmark.lastActivePanelIndex)
		bookmark.recordActive("page-1", index = 5)

		assertEquals(5, bookmark.consumeForPageTurn("page-1", true, 1, 1..5))
		assertEquals(5, bookmark.lastActivePanelIndex)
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
