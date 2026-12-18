package org.koitharu.kotatsu.reader.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelQuadrantFallbackTest {

	@Test
	fun `empty, full-page and bubble-less detections use quadrants`() {
		assertTrue(needsPanelQuadrantFallback(emptyList(), hasSpeechBubbles = true))
		assertTrue(needsPanelQuadrantFallback(listOf(Panel(0f, 0f, 0.95f, 1f)), hasSpeechBubbles = true))
		assertTrue(needsPanelQuadrantFallback(listOf(Panel(0f, 0f, 0.5f, 0.5f)), hasSpeechBubbles = false))
	}

	@Test
	fun `normal panel detections remain unchanged when bubbles are present`() {
		assertFalse(needsPanelQuadrantFallback(listOf(Panel(0f, 0f, 0.5f, 0.5f)), hasSpeechBubbles = true))
	}

	@Test
	fun `quadrants follow the selected reading direction`() {
		val topLeft = Panel(0f, 0f, 0.5f, 0.5f)
		val topRight = Panel(0.5f, 0f, 1f, 0.5f)
		val bottomLeft = Panel(0f, 0.5f, 0.5f, 1f)
		val bottomRight = Panel(0.5f, 0.5f, 1f, 1f)

		assertEquals(listOf(topLeft, topRight, bottomLeft, bottomRight), panelQuadrants(rightToLeft = false))
		assertEquals(listOf(topRight, topLeft, bottomRight, bottomLeft), panelQuadrants(rightToLeft = true))
	}
}
