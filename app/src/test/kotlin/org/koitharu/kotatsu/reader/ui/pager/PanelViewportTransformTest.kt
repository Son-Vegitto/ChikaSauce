package org.koitharu.kotatsu.reader.ui.pager

import org.junit.Assert.assertEquals
import org.junit.Test
import org.koitharu.kotatsu.reader.detection.Panel

class PanelViewportTransformTest {

	@Test
	fun `panel target scale fits measured viewport without default scale clamp`() {
		val panel = Panel(0.02f, 0.02f, 0.48f, 0.48f)
		val fit = panelTargetScale(
			panel = panel,
			sourceWidth = 1000f,
			sourceHeight = 1200f,
			viewWidth = 300f,
			viewHeight = 400f,
		)
		assertEquals(300f * 0.98f / 460f, fit, 0.001f)

		val tall = panelTargetScale(
			panel = Panel(0.25f, 0f, 0.75f, 0.9f),
			sourceWidth = 1000f,
			sourceHeight = 2000f,
			viewWidth = 400f,
			viewHeight = 800f,
		)
		assertEquals(800f * 0.98f / 1800f, tall, 0.001f)

		val bounded = panelTargetScale(
			panel = panel,
			sourceWidth = 1000f,
			sourceHeight = 1200f,
			viewWidth = 300f,
			viewHeight = 400f,
			minScale = 1.5f,
		)
		assertEquals(1.5f, bounded, 0.0001f)
	}

	@Test
	fun `panel center is adjusted for viewport offset at target scale`() {
		assertEquals(
			PanelSourcePoint(550f, 650f),
			centerPanelInViewport(
				panelCenter = PanelSourcePoint(500f, 700f),
				imageCenter = PanelSourcePoint(800f, 800f),
				viewportCenter = PanelSourcePoint(700f, 900f),
				scaleRatio = 0.5f,
			),
		)
	}

	@Test
	fun `compositor transform maps target camera center to the view pivot`() {
		assertEquals(
			PanelViewTransform(2f, 60f, 60f),
			panelViewTransform(
				currentScale = 1f,
				targetScale = 2f,
				currentCenter = PanelSourcePoint(20f, 30f),
				pivot = PanelSourcePoint(50f, 60f),
			),
		)
	}

	@Test
	fun `compositor transform also maps zoomed camera back to overview`() {
		assertEquals(
			PanelViewTransform(0.5f, -15f, -20f),
			panelViewTransform(
				currentScale = 2f,
				targetScale = 1f,
				currentCenter = PanelSourcePoint(80f, 100f),
				pivot = PanelSourcePoint(50f, 60f),
			),
		)
	}
}
