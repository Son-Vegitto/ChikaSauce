package org.koitharu.kotatsu.reader.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koitharu.kotatsu.reader.domain.TapGridArea
import org.koitharu.kotatsu.reader.domain.navigationDelta

class PanelPipelineTest {

	@Test
	fun `empty detections use Chika whole-page fallback planning`() {
		val result = PanelPipeline.zoomRegions(
			panels = emptyList(),
			bubbles = emptyList(),
			pageW = 800,
			pageH = 1200,
			rightToLeft = true,
		)

		assertEquals(panelQuadrants(rightToLeft = true), result)
	}

	@Test
	fun `null empty whole-page and bubble-less detections resolve to reading-order quadrants`() {
		val ltr = panelQuadrants(rightToLeft = false)
		val rtl = panelQuadrants(rightToLeft = true)

		assertEquals(ltr, PanelPipeline.resolveReaderPanels(null, hasSpeechBubbles = true, rightToLeft = false))
		assertEquals(rtl, PanelPipeline.resolveReaderPanels(emptyList(), hasSpeechBubbles = true, rightToLeft = true))
		assertEquals(
			ltr,
			PanelPipeline.resolveReaderPanels(
				listOf(Panel(0f, 0f, 0.92f, 0.95f)),
				hasSpeechBubbles = true,
				rightToLeft = false,
			),
		)
		val normal = listOf(Panel(0f, 0f, 0.45f, 0.45f), Panel(0.5f, 0.5f, 1f, 1f))
		assertEquals(ltr, PanelPipeline.resolveReaderPanels(normal, hasSpeechBubbles = false, rightToLeft = false))
		assertEquals(normal, PanelPipeline.resolveReaderPanels(normal, hasSpeechBubbles = true, rightToLeft = false))
		// A single wide strip is not a whole-page box because it does not cover the full height.
		val strip = listOf(Panel(0f, 0f, 0.99f, 0.5f))
		assertEquals(strip, PanelPipeline.resolveReaderPanels(strip, hasSpeechBubbles = true, rightToLeft = false))
	}

	@Test
	fun `resolved reader panels are ordered by rows and active direction`() {
		val topLeft = Panel(0f, 0f, 0.45f, 0.45f)
		val topRight = Panel(0.55f, 0f, 1f, 0.45f)
		val bottomLeft = Panel(0f, 0.55f, 0.45f, 1f)
		val bottomRight = Panel(0.55f, 0.55f, 1f, 1f)
		val shuffled = listOf(bottomRight, topLeft, bottomLeft, topRight)

		assertEquals(
			listOf(topLeft, topRight, bottomLeft, bottomRight),
			PanelPipeline.resolveReaderPanels(shuffled, hasSpeechBubbles = true, rightToLeft = false),
		)
		assertEquals(
			listOf(topRight, topLeft, bottomRight, bottomLeft),
			PanelPipeline.resolveReaderPanels(shuffled, hasSpeechBubbles = true, rightToLeft = true),
		)
	}

	@Test
	fun `whole-page detections use reading-order quadrants`() {
		assertEquals(
			panelQuadrants(rightToLeft = true),
			PanelPipeline.zoomRegions(
				panels = listOf(Panel.FULL_PAGE),
				bubbles = emptyList(),
				pageW = 800,
				pageH = 1200,
				rightToLeft = true,
			),
		)
	}

	@Test
	fun `near-square viewports keep the same panels and recompute fits from measured dimensions`() {
		val pageW = 1000
		val pageH = 1200
		val panels = listOf(
			Panel(0.05f, 0.05f, 0.45f, 0.45f),
			Panel(0.55f, 0.05f, 0.95f, 0.45f),
			Panel(0.05f, 0.55f, 0.45f, 0.95f),
			Panel(0.55f, 0.55f, 0.95f, 0.95f),
		)

		val landscape = PanelPipeline.planForViewport(
			panels, emptyList(), pageW, pageH, viewWidth = 1080f, viewHeight = 1000f, rightToLeft = false,
		)
		val portrait = PanelPipeline.planForViewport(
			panels, emptyList(), pageW, pageH, viewWidth = 1000f, viewHeight = 1080f, rightToLeft = false,
		)

		assertEquals(4, landscape.size)
		assertEquals(4, portrait.size)
		assertEquals(landscape.map { it.panel }, portrait.map { it.panel })
		panels.zip(landscape).forEach { (source, planned) ->
			assertEquals(source.centerX, planned.panel.centerX, 0.0001f)
			assertEquals(source.centerY, planned.panel.centerY, 0.0001f)
		}

		val planned = landscape[0].panel
		val panelWidth = planned.width * pageW
		val panelHeight = planned.height * pageH
		val landscapeFit = minOf(1080f * 0.98f / panelWidth, 1000f * 0.98f / panelHeight)
		val portraitFit = minOf(1000f * 0.98f / panelWidth, 1080f * 0.98f / panelHeight)
		assertEquals(landscapeFit, landscape[0].targetScale, 0.001f)
		assertEquals(portraitFit, portrait[0].targetScale, 0.001f)
		assertTrue(landscapeFit != portraitFit)

		// Pixel fit is used directly even when it is below a page's default 1x scale.
		val small = PanelPipeline.planForViewport(
			panels, emptyList(), pageW, pageH, viewWidth = 300f, viewHeight = 400f, rightToLeft = false,
		)
		val smallPanel = small[0].panel
		val smallFit = minOf(
			300f * 0.98f / (smallPanel.width * pageW),
			400f * 0.98f / (smallPanel.height * pageH),
		)
		assertEquals(smallFit, small[0].targetScale, 0.001f)
		assertTrue(small[0].targetScale < 1f)
	}

	@Test
	fun `right side advances and left side goes back in either reading direction`() {
		assertEquals(-1, TapGridArea.CENTER_LEFT.navigationDelta())
		assertEquals(1, TapGridArea.CENTER_RIGHT.navigationDelta())
	}
}
