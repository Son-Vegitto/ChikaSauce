package org.koitharu.kotatsu.reader.domain

enum class TapGridArea {

	TOP_LEFT,
	TOP_CENTER,
	TOP_RIGHT,
	CENTER_LEFT,
	CENTER,
	CENTER_RIGHT,
	BOTTOM_LEFT,
	BOTTOM_CENTER,
	BOTTOM_RIGHT;
}

internal fun TapGridArea.panelStepDelta(rightToLeft: Boolean): Int? {
	val isLeftSide = when (this) {
		TapGridArea.TOP_LEFT, TapGridArea.CENTER_LEFT, TapGridArea.BOTTOM_LEFT -> true
		TapGridArea.TOP_RIGHT, TapGridArea.CENTER_RIGHT, TapGridArea.BOTTOM_RIGHT -> false
		else -> return null
	}
	return if (isLeftSide != rightToLeft) 1 else -1
}
