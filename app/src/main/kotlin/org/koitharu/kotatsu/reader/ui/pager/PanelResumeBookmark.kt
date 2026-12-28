package org.koitharu.kotatsu.reader.ui.pager

/**
 * Remembers the last active panel slot for the visible page(s).
 *
 * The bookmark is intentionally tiny and platform-free so its invariants can be unit tested:
 * - it survives zooming out to the full-page viewport;
 * - a single-step page-turn tap from overview resumes the remembered panel while keeping it;
 * - page changes, disabling panel stepping, and out-of-bounds panel lists clear it;
 * - it is only used by panel stepping, never by sequential bubble stepping.
 */
internal class PanelResumeBookmark<K : Any> {

	var lastActivePanelIndex: Int? = null
		private set

	private var pageKey: K? = null

	fun recordActive(pageKey: K?, index: Int) {
		if (pageKey == null || index <= 0) return
		if (this.pageKey != null && this.pageKey != pageKey) clear()
		this.pageKey = pageKey
		lastActivePanelIndex = index
	}

	fun onPageShown(pageKey: K?) {
		if (this.pageKey != null && this.pageKey != pageKey) clear()
	}

	fun consumeForPageTurn(
		pageKey: K?,
		fromOverview: Boolean,
		delta: Int,
		validIndices: IntRange,
	): Int? {
		if (!fromOverview || (delta != 1 && delta != -1)) return null
		if (pageKey == null || this.pageKey != pageKey) {
			if (this.pageKey != null && this.pageKey != pageKey) clear()
			return null
		}
		val index = lastActivePanelIndex ?: return null
		if (index !in validIndices) {
			clear()
			return null
		}
		// Keep the bookmark alive so repeated zoom-out/resume cycles return to the active panel.
		return index
	}

	fun onPanelsCompleted() = clear()

	fun clear() {
		pageKey = null
		lastActivePanelIndex = null
	}
}
