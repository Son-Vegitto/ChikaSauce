package org.koitharu.kotatsu.reader.ui.pager

/**
 * Number of forward taps needed before the guide turns to the next page when starting from the
 * page overview. Both guided stepping modes reserve a trailing "completed" slot before turning:
 * overview -> stops (1..n) -> completed -> next page. No-op panel stops are skipped.
 */
internal fun forwardTapsToPageTurn(
	stopCount: Int,
	isNoOp: (Int) -> Boolean = { false },
): Int {
	val lastSlot = stopCount + 1
	var index = 0
	var taps = 0
	while (taps < stopCount + 2) {
		taps++
		var next = index + 1
		while (next in 1..stopCount && isNoOp(next - 1)) {
			next++
		}
		if (next > lastSlot) return taps
		index = next
	}
	return taps
}

/**
 * True when stepping from the overview would reach the next page in at most two forward taps.
 * That is the degenerate fallback case: there are no usable stops (or all panel stops are no-ops),
 * so the first tap only enters the trailing slot and the second turns the page. Such pages must
 * use the four-quadrant fallback instead of collapsing panel/bubble stepping.
 */
internal fun collapsesToTwoTapPageTurn(
	stopCount: Int,
	isNoOp: (Int) -> Boolean = { false },
): Boolean = forwardTapsToPageTurn(stopCount, isNoOp) <= 2
