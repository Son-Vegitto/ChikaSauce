package org.koitharu.kotatsu.reader.detection

import android.graphics.Bitmap

/**
 * Something that finds the panels on a page. Implementations: [MlPanelDetector] (TFLite) and
 * [NoopPanelSource] (whole page only).
 *
 * Returns panels in reading order, normalized to `[0, 1]`. An empty result means detection failed
 * or found no panels; guided panel reading can then use its quadrant fallback.
 */
interface PanelSource {
    fun detect(page: Bitmap, rightToLeft: Boolean = false): List<Panel>
}

/** Used when no detector is available; the reader just shows whole pages. */
object NoopPanelSource : PanelSource {
    override fun detect(page: Bitmap, rightToLeft: Boolean): List<Panel> = listOf(Panel.FULL_PAGE)
}
