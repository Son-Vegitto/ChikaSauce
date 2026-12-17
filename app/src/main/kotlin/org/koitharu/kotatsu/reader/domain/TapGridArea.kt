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
		TOP_LEFT, CENTER_LEFT, BOTTOM_LEFT -> true
		TOP_RIGHT, CENTER_RIGHT, BOTTOM_RIGHT -> false
		else -> return null
	}
	return if (isLeftSide != rightToLeft) 1 else -1
}
