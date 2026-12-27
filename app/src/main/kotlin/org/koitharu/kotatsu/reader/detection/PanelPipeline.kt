package org.koitharu.kotatsu.reader.detection

/**
 * The full shared post-detection pipeline in one call: raw detected boxes go in, final zoom
 * regions in reading order come out. Failed or empty detections fall back to the four quadrants
 * in reading order, so panel reading never silently loses the page or collapses to one stop.
 * Platform readers should call this rather than composing [PanelOrdering] and [PanelPlanner]
 * themselves so both stay in sync.
 */
object PanelPipeline {
    /**
     * Each framed panel is grown by this fraction of its own size on every side, so the reader shows
     * a little context around it instead of hugging the detected box edge-to-edge. Detected boxes run
     * tight and clip overflowing speech bubbles / furigana / SFX; this breathing room brings them back
     * into frame. At the reader's `fill = 0.98` framing, ~5.7% per side leaves the *original* panel
     * filling ~88% of the screen (a ~12% gap). Only real panels are padded — the whole-page intro/outro
     * slots the reader synthesizes aren't in this list, so they still fill the screen.
     */
    private const val PANEL_MARGIN = 0.057f

    fun zoomRegions(
        panels: List<Panel>,
        bubbles: List<Panel>,
        pageW: Int,
        pageH: Int,
        rightToLeft: Boolean,
    ): List<Panel> {
        if (panels.isEmpty() || hasSingleFullPagePanel(panels)) {
            return panelQuadrants(rightToLeft)
        }
        // Add any large, roughly-rectangular region the model left uncovered as a panel, so missed
        // panels get numbered too — then order and plan as usual.
        // Manga (read right-to-left) is paced panel-by-panel, so it uses a profile that merges far
        // less aggressively; Western LTR comics keep the default grid-friendly merging.
        val config = if (rightToLeft) PanelPlanner.Config.MANGA else PanelPlanner.Config()
        val filled = PanelGapFiller.fill(panels)
        val ordered = PanelOrdering.order(filled, rightToLeft)
        val planned = PanelPlanner.plan(ordered, bubbles, pageW, pageH, rightToLeft, config)
        if (planned.size >= 2) return pad(planned)
        // The model found nothing usable (or it collapsed to a single region): use four quadrants
        // in reading order rather than collapsing panel reading to a single whole-page stop.
        return panelQuadrants(rightToLeft)
    }

    /**
     * Whether a raw detection still needs a speech-bubble presence check before the reader trusts
     * it. Empty and whole-page detections already fall back to quadrants on their own.
     */
    fun needsSpeechBubbleCheck(panels: List<Panel>?): Boolean =
        !panels.isNullOrEmpty() && !hasSingleFullPagePanel(panels)

    /**
     * Final panel list used by the reader for one page: failed/missing inference, a single
     * whole-page box, or a page without speech bubbles all fall back to the four quadrants in
     * reading order (LTR: TL, TR, BL, BR; RTL: TR, TL, BL, BR).
     */
    fun resolveReaderPanels(
        panels: List<Panel>?,
        hasSpeechBubbles: Boolean,
        rightToLeft: Boolean,
    ): List<Panel> = if (
        panels.isNullOrEmpty() || hasSingleFullPagePanel(panels) || !hasSpeechBubbles
    ) {
        panelQuadrants(rightToLeft)
    } else {
        PanelOrdering.order(panels, rightToLeft)
    }

    /**
     * The same shared planning path, with each final region paired with its fit scale for the real
     * measured viewport. The viewport dimensions only affect the fit scale, never which panels are
     * kept or merged, so near-square portrait/landscape windows behave deterministically.
     */
    fun planForViewport(
        panels: List<Panel>,
        bubbles: List<Panel>,
        pageW: Int,
        pageH: Int,
        viewWidth: Float,
        viewHeight: Float,
        rightToLeft: Boolean,
        minScale: Float = 0f,
        fill: Float = 0.98f,
    ): List<PanelPlanner.PlannedPanel> = zoomRegions(panels, bubbles, pageW, pageH, rightToLeft).map { panel ->
        PanelPlanner.PlannedPanel(
            panel = panel,
            targetScale = PanelPlanner.viewportTargetScale(
                panel = panel,
                pageW = pageW,
                pageH = pageH,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
                minScale = minScale,
                fill = fill,
            ),
        )
    }

    /** Grows each panel by [PANEL_MARGIN] of its own size per side, clamped to the page. */
    private fun pad(panels: List<Panel>): List<Panel> = panels.map { p ->
        val dx = p.width * PANEL_MARGIN
        val dy = p.height * PANEL_MARGIN
        Panel(
            (p.left - dx).coerceAtLeast(0f),
            (p.top - dy).coerceAtLeast(0f),
            (p.right + dx).coerceAtMost(1f),
            (p.bottom + dy).coerceAtMost(1f),
        )
    }
}
