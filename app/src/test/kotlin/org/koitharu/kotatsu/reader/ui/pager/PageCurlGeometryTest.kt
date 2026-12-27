package org.koitharu.kotatsu.reader.ui.pager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageCurlGeometryTest {

	@Test
	fun `drag progress follows reading direction and turn direction`() {
		assertEquals(0.4f, pageCurlDragProgress(-400f, 1000f, rightToLeft = false, forward = true), 0.0001f)
		assertEquals(0.4f, pageCurlDragProgress(400f, 1000f, rightToLeft = true, forward = true), 0.0001f)
		assertEquals(0.4f, pageCurlDragProgress(400f, 1000f, rightToLeft = false, forward = false), 0.0001f)
		assertEquals(0.4f, pageCurlDragProgress(-400f, 1000f, rightToLeft = true, forward = false), 0.0001f)
		// Dragging the other way never starts a turn in the requested direction.
		assertEquals(0f, pageCurlDragProgress(400f, 1000f, rightToLeft = false, forward = true), 0.0001f)
		assertEquals(0f, pageCurlDragProgress(-400f, 1000f, rightToLeft = true, forward = true), 0.0001f)
		// Progress is clamped to the normalized range.
		assertEquals(1f, pageCurlDragProgress(-1500f, 1000f, rightToLeft = false, forward = true), 0.0001f)
		assertEquals(0f, pageCurlDragProgress(-100f, 0f, rightToLeft = false, forward = true), 0.0001f)
	}

	@Test
	fun `turn velocity is signed toward the active turn`() {
		assertEquals(1200f, pageCurlTurnVelocity(-1200f, rightToLeft = false, forward = true), 0.0001f)
		assertEquals(1200f, pageCurlTurnVelocity(1200f, rightToLeft = true, forward = true), 0.0001f)
		assertEquals(800f, pageCurlTurnVelocity(800f, rightToLeft = false, forward = false), 0.0001f)
		assertEquals(-900f, pageCurlTurnVelocity(900f, rightToLeft = false, forward = true), 0.0001f)
	}

	@Test
	fun `releasing completes on distance or a forward fling and cancels against it`() {
		assertTrue(shouldCompletePageCurl(0.5f, 0f))
		assertFalse(shouldCompletePageCurl(0.2f, 0f))
		assertTrue(shouldCompletePageCurl(0.2f, 800f))
		assertFalse(shouldCompletePageCurl(0.2f, 600f))
		assertFalse(shouldCompletePageCurl(0.8f, -700f))
		assertTrue(shouldCompletePageCurl(0.8f, -500f))
	}

	@Test
	fun `curl geometry unfolds forward and backward symmetrically`() {
		val width = 1000f
		val right = { u: Float, p: Float -> computeSinglePageCurlX(u, width, p, fromRight = true, back = false) }
		val left = { u: Float, p: Float -> computeSinglePageCurlX(u, width, p, fromRight = false, back = false) }

		assertEquals(0f, right(0f, 0f), 0.001f)
		assertEquals(width, right(1f, 0f), 0.001f)
		assertEquals(0f, right(0f, 1f), 0.001f)
		assertEquals(0f, right(1f, 1f), 0.001f)
		assertEquals(0f, left(0f, 0f), 0.001f)
		assertEquals(width, left(1f, 0f), 0.001f)
		assertEquals(width, left(0f, 1f), 0.001f)

		val progress = 0.5f
		for (step in 0..10) {
			val u = step / 10f
			assertEquals(width - right(u, progress), left(1f - u, progress), 0.001f)
		}
		val apex = right(1f, 0.5f)
		assertTrue(apex > right(1f, 1f))
		assertTrue(apex < right(1f, 0f))
		assertTrue(right(0.5f, progress) in 0f..width)
	}

	@Test
	fun `back face stays bounded and mirrors the folded sheet`() {
		val width = 1000f
		val progress = 0.5f
		val front = computeSinglePageCurlX(0.5f, width, progress, fromRight = true, back = false)
		val back = computeSinglePageCurlX(0.5f, width, progress, fromRight = true, back = true)
		assertTrue(back in 0f..width)
		assertTrue(front in 0f..width)
		assertNotEquals(front, back, 0.001f)
		assertEquals(0f, computeSinglePageCurlX(0.5f, width, 1f, fromRight = true, back = true), 0.001f)
	}

	@Test
	fun `horizontal drag starts the curl immediately`() {
		val tracker = PageCurlGestureTracker(touchSlop = 8f)
		tracker.start(100f, 100f)
		assertEquals(PageCurlGestureDecision.NONE, tracker.move(104f, 100f))
		assertEquals(PageCurlGestureDecision.START_CURL, tracker.move(110f, 100f))
		assertEquals(10f, tracker.dragX(110f), 0.001f)
	}

	@Test
	fun `vertical pre-slide is claimed and can still start a horizontal curl`() {
		val tracker = PageCurlGestureTracker(touchSlop = 8f)
		tracker.start(100f, 100f)
		assertEquals(PageCurlGestureDecision.NONE, tracker.move(100f, 106f))
		assertEquals(PageCurlGestureDecision.CLAIM_GESTURE, tracker.move(100f, 115f))
		assertTrue(tracker.isClaimed)
		// Keep following the finger while the drag remains vertical.
		assertEquals(PageCurlGestureDecision.CONSUME, tracker.move(102f, 140f))
		assertEquals(PageCurlGestureDecision.CONSUME, tracker.move(105f, 150f))
		// Turning horizontal starts the turn relative to the vertical pivot.
		assertEquals(PageCurlGestureDecision.CONSUME, tracker.move(108f, 150f))
		assertEquals(PageCurlGestureDecision.START_CURL, tracker.move(114f, 150f))
		assertEquals(9f, tracker.dragX(114f), 0.001f)
	}

	@Test
	fun `vertical pre-slide can start a leftward curl`() {
		val tracker = PageCurlGestureTracker(touchSlop = 8f)
		tracker.start(200f, 100f)
		assertEquals(PageCurlGestureDecision.CLAIM_GESTURE, tracker.move(200f, 120f))
		assertEquals(PageCurlGestureDecision.START_CURL, tracker.move(188f, 120f))
		assertEquals(-12f, tracker.dragX(188f), 0.001f)
	}

	@Test
	fun `reset clears pending gesture state`() {
		val tracker = PageCurlGestureTracker(touchSlop = 8f)
		tracker.start(100f, 100f)
		assertEquals(PageCurlGestureDecision.CLAIM_GESTURE, tracker.move(100f, 120f))
		tracker.reset()
		assertFalse(tracker.isTracking)
		assertFalse(tracker.isClaimed)
		assertEquals(PageCurlGestureDecision.NONE, tracker.move(150f, 120f))
	}
}
