package org.koitharu.kotatsu.reader.ui.pager

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.OnBackPressedCallback
import androidx.core.animation.doOnEnd
import androidx.core.graphics.withSave
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.ancestors
import androidx.core.view.descendants
import androidx.core.view.isVisible
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.prefs.ReaderMode
import org.koitharu.kotatsu.core.util.ext.HapticEffect
import org.koitharu.kotatsu.core.util.ext.hapticFeedback
import org.koitharu.kotatsu.core.util.ext.setContentDescriptionAndTooltip
import org.koitharu.kotatsu.databinding.ViewGuidedReadingBinding
import org.koitharu.kotatsu.reader.detection.Panel
import org.koitharu.kotatsu.reader.detection.PanelPipeline
import org.koitharu.kotatsu.reader.detection.PanelSource
import org.koitharu.kotatsu.reader.detection.panelQuadrants
import org.koitharu.kotatsu.reader.ui.pager.standard.ReaderPageImageView
import org.koitharu.kotatsu.reader.ui.pager.webtoon.WebtoonImageView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** A temporary close-up. The pager, scroll position and the user's own zoom never move. */
private const val PANEL_SCALE_EPSILON = 0.001f
private const val PANEL_CENTER_EPSILON = 1f
internal typealias PageIdentity = Triple<Long, Long, Boolean>

internal enum class BubbleZoomResult { MISS, DETECTED, OPENED }

internal class SpeechBubbleZoom(
	private val root: ViewGroup,
	private val reader: ViewGroup,
	private val activePages: () -> Set<PageIdentity>?,
	private val isRightToLeft: () -> Boolean,
) : OnBackPressedCallback(false) {
	private var animation: ValueAnimator? = null
	private var lastBubble: Pair<PageIdentity?, RectF>? = null

	override fun handleOnBackPressed() {
		dismiss()
	}

	fun dismiss(animate: Boolean = true, onEnd: (() -> Unit)? = null) {
		val motion = animation
		if (motion == null) {
			onEnd?.invoke()
			return
		}
		// Detached: it shrinks back on its own while the next close-up opens.
		animation = null
		val wasOpen = isEnabled
		isEnabled = false
		if (animate && wasOpen) {
			motion.doOnEnd { onEnd?.invoke() }
			motion.reverse()
		} else {
			motion.end()
			onEnd?.invoke()
		}
	}

	private fun pages(): List<Page> {
		val active = activePages() ?: return emptyList()
		return reader.descendants.filterIsInstance<SubsamplingScaleImageView>()
		.filter { it.isShown && it.isReady && it.getTag(R.id.tag_pdf_layer) == null }
		.mapNotNull { it.visiblePage() }
		.filter { it.identity in active }
		.toList()
	}

	private fun isCurrentSelection(expected: List<Page>): Boolean {
		val expectedPages = expected.map { it.image to it.identity }
		return pages().map { it.image to it.identity } == expectedPages
	}

	private fun scanPages() = reader.descendants.filterIsInstance<SubsamplingScaleImageView>()
		.filter { it.isShown && it.isReady && it.getTag(R.id.tag_pdf_layer) == null }
		.mapNotNull { it.visiblePage(includeOffscreen = true) }.toList()

	fun pageIdentityAt(rawX: Float, rawY: Float): PageIdentity? =
		pages().firstOrNull { it.bounds.contains(rawX, rawY) }?.identity

	fun isLastBubbleAt(identity: PageIdentity, rawX: Float, rawY: Float): Boolean =
		lastBubble?.let { (lastIdentity, bounds) ->
			lastIdentity == identity && bounds.contains(rawX, rawY)
		} == true

	private fun room(): RectF? {
		val insets = ViewCompat.getRootWindowInsets(root)?.getInsets(
			WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
		) ?: return null
		val margin = 12 * root.resources.displayMetrics.density
		return RectF(
			insets.left.toFloat(), insets.top.toFloat(),
			(root.width - insets.right).toFloat(), (root.height - insets.bottom).toFloat(),
		).apply { inset(margin, margin) }
	}

	private fun List<Page>.sample(patch: RectF, scale: Float, w: Int, h: Int): IntArray? {
		val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
		return try {
			draw(Canvas(bitmap), patch, scale, unfiltered = true)
			IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
		} catch (_: IllegalArgumentException) {
			// Hardware-only tiles cannot be sampled with a software canvas.
			null
		} finally {
			bitmap.recycle()
		}
	}

	private class Stop(val sources: List<Page>, val target: Target, val fallback: Boolean = false)

	/** Steps through speech bubbles on the visible page(s), optionally exposing the navigation pill. */
	inner class Guide(
		private val scope: CoroutineScope,
		private val zoomLevel: () -> Int,
		private val turn: (Int) -> Unit,
		private val onStep: () -> Unit = {},
		private val dock: ViewGuidedReadingBinding? = null,
	) : ViewTreeObserver.OnPreDrawListener {
		private val worker = Dispatchers.Default.limitedParallelism(1)
		private var job: Job? = null
		private var scanGeneration = 0L
		private var lastRoom: RectF? = null
		private var visible = emptyList<Page>()
		private var stops = emptyList<Stop>()
		private var index = 0
		private var pendingMove = 0
		private var pageCompleted = false
		private var selectionKey: List<PageIdentity>? = null
		private val progressBySelection = HashMap<List<PageIdentity>, GuideProgress>()
		// Set when the arrows turned the page: going back, the next "previous" starts from its last bubble.
		private var entering = 0
		private var enteredAt = 0L
		private var chapter: Long? = null
		private var memory = LetterBank()
		private var mode: ReaderMode? = null
		private var orderedRightToLeft: Boolean? = null

		init {
			// Holding the number goes back to the whole page; a stray tap does nothing.
			dock?.position?.setOnLongClickListener {
				it.hapticFeedback(HapticEffect.BUBBLE_POP)
				overview()
				true
			}
			root.viewTreeObserver.addOnPreDrawListener(this)
			dock?.root?.isVisible = true
			updatePositionButton()
		}

		fun close() {
			root.viewTreeObserver.removeOnPreDrawListener(this)
			scanGeneration++
			job?.cancel()
			job = null
			lastRoom = null
			pendingMove = 0
			dismiss(false)
			dock?.root?.isVisible = false
			dock?.previous?.setOnClickListener(null)
			dock?.next?.setOnClickListener(null)
			dock?.position?.setOnLongClickListener(null)
		}

		fun reset(id: Long?, readerMode: ReaderMode?) {
			scanGeneration++
			lastRoom = null
			progressBySelection.clear()
			selectionKey = null
			if (chapter != id) {
				memory = LetterBank()
			}
			chapter = id
			mode = readerMode
			orderedRightToLeft = isRightToLeft()
			// Right-to-left pages move forward with the left arrow.
			val forward = if (readerMode == ReaderMode.REVERSED) -1 else 1
			dock?.previous?.setOnClickListener {
				it.hapticFeedback(HapticEffect.BUBBLE_POP)
				move(-forward)
			}
			dock?.next?.setOnClickListener {
				it.hapticFeedback(HapticEffect.BUBBLE_POP)
				move(forward)
			}
			dock?.previous?.contentDescription = root.resources.getString(if (forward < 0) R.string.guided_next else R.string.guided_previous)
			dock?.next?.contentDescription = root.resources.getString(if (forward < 0) R.string.guided_previous else R.string.guided_next)
			visible = emptyList()
			job?.cancel()
			job = null
			pendingMove = 0
			stops = emptyList()
			overview()
			root.invalidate()
		}

		fun isSteppingActive(): Boolean = (index in 1..stops.size && isEnabled) || pendingMove != 0

		fun overview() {
			dismiss()
			index = 0
			pageCompleted = false
			saveProgress()
			updatePositionButton()
		}

		fun step(delta: Int) = move(delta)

		private fun updatePositionButton() {
			val position = dock?.position ?: return
			val scanning = visible.isEmpty() || job?.isActive == true
			position.text = root.resources.getString(
				R.string.guided_position,
				if (index in 1..stops.size) index.toString() else "–",
				if (scanning) "–" else stops.size.toString(),
			)
			position.alpha = if (scanning) 0.55f else 1f
		}

		private fun move(delta: Int) {
			onStep()
			if (job?.isActive == true || visible.isEmpty()) {
				pendingMove = delta
				return
			}
			if (!isCurrentSelection(visible)) return
			pendingMove = 0
			if (stops.isEmpty()) {
				// A page without stops must never turn on the second forward tap. Force a rescan
				// and wait for the quadrant fallback instead.
				scanGeneration++
				job?.cancel()
				job = null
				visible = emptyList()
				lastRoom = null
				overview()
				root.invalidate()
				return
			}
			val next = if (pageCompleted) {
				if (delta > 0) {
					entering = delta
					enteredAt = SystemClock.uptimeMillis()
					turn(delta)
					return
				}
				pageCompleted = false
				stops.size
			} else {
				index + delta
			}
			if (next == 0) return overview()
			if (index == stops.size && delta > 0) {
				index = stops.size
				pageCompleted = true
				saveProgress()
				updatePositionButton()
				dismiss()
				return
			}
			if (next !in 1..stops.size) {
				index = 0
				updatePositionButton()
				entering = delta
				enteredAt = SystemClock.uptimeMillis()
				dismiss(onEnd = { turn(delta) })
				saveProgress()
				return
			}
			val stop = stops[next - 1]
			val page = stop.sources.first()
			val room = availableRoom() ?: return
			dismiss()
			if (enlarge(
					stop.sources,
					stop.target,
					page,
					page.image.getCenter(),
					room,
					zoomLevel(),
					force = stop.fallback,
				) || stop.fallback
			) {
				index = next
				saveProgress()
				updatePositionButton()
			}
		}

		private fun saveProgress() {
			selectionKey?.let { progressBySelection[it] = GuideProgress(index, pageCompleted) }
		}

		private fun availableRoom(): RectF? {
			val density = root.resources.displayMetrics.density
			return room()?.apply {
				val dockTop = dock?.root?.y
				if (dock?.root?.isVisible == true && dockTop != null && dockTop > top + 120 * density) {
					bottom = minOf(bottom, dockTop - 8 * density)
				}
			}?.takeIf { it.height() > 0 }
		}

		override fun onPreDraw(): Boolean {
			val direction = isRightToLeft()
			if (orderedRightToLeft != null && orderedRightToLeft != direction) {
				// Direction changed while this page was cached: drop the old ordering and rescan.
				progressBySelection.clear()
				selectionKey = null
				visible = emptyList()
				stops = emptyList()
				scanGeneration++
				job?.cancel()
				job = null
				lastRoom = null
				pendingMove = 0
				index = 0
				pageCompleted = false
				entering = 0
				enteredAt = 0L
				dismiss()
				updatePositionButton()
			}
			orderedRightToLeft = direction
			val current = pages()
			val space = availableRoom()
			val roomChanged = lastRoom != null && lastRoom != space
			if (current == visible && !roomChanged) return true
			val nextKey = selectionKey(current)
			val sameSelection = nextKey != null && nextKey == selectionKey
			if (!roomChanged && sameSelection && current.any { page ->
					val previousScale = visible.firstOrNull {
						it.image === page.image && it.identity == page.identity
					}?.imageScale
					previousScale != null && page.image.scale > previousScale * 1.02f
				}
			) {
				return true
			}
			saveProgress()
			if (space == null) {
				// Insets/layout are not ready yet. Retry from preDraw instead of caching empty stops.
				scanGeneration++
				job?.cancel()
				job = null
				lastRoom = null
				visible = emptyList()
				stops = emptyList()
				pendingMove = 0
				updatePositionButton()
				return true
			}
			visible = current
			selectionKey = nextKey
			job?.cancel()
			pendingMove = 0
			stops = emptyList()
			val generation = ++scanGeneration
			val rtlOrder = direction
			val order = if (rtlOrder) BubbleOrder.RTL else BubbleOrder.LTR
			val expectedRoom = RectF(space)
			lastRoom = RectF(expectedRoom)
			job = scope.launch {
				// Wait for page turns, pans and pinches to settle before reading the tiles.
				delay(160)
				ensureActive()
				if (generation != scanGeneration) return@launch
				val result = ArrayList<Stop>()
				for (page in current.sortedBy { if (rtlOrder) -it.bounds.left else it.bounds.left }) {
					ensureActive()
					if (generation != scanGeneration || orderedRightToLeft != rtlOrder) return@launch
					val sources = listOf(page)
					val patch = RectF(page.bounds)
					val pageStops = ArrayList<Stop>()
					if (patch.width() >= 50f && patch.height() >= 30f) {
						val resolution = if (patch.width() > patch.height()) 1200f else 760f
						val scale = minOf(resolution / patch.width(), 1620f / patch.height())
						val w = ceil(patch.width() * scale).toInt()
						val h = ceil(patch.height() * scale).toInt()
						val hits = if (w > 0 && h > 0) {
							try {
								val sampled = sources.sample(patch, scale, w, h)
								if (sampled != null) {
									val bank = memory
									withContext(worker) {
										GuidedPage(sampled, w, h).scan(
											order,
											{ it.width < w * .92 && it.height < 1200 },
											bank,
										) {
											ensureActive()
										}
									}
								} else {
									emptyList()
								}
							} catch (e: CancellationException) {
								throw e
							} catch (_: Throwable) {
								emptyList()
							}
						} else {
							emptyList()
						}
						ensureActive()
						if (generation != scanGeneration || orderedRightToLeft != rtlOrder) return@launch
						for (hit in hits) {
							val origin = RectF(patch).apply { offset(hit.x / scale, hit.y / scale) }
							val target = Target(origin, hit.bubble, scale)
							if (target.fit(expectedRoom) >= 1.1f) pageStops.add(Stop(sources, target))
						}
					}
					if (pageStops.isEmpty()) {
						// Zero detected bubbles (or a failed scan): always step through all four
						// quadrants in reading order, even if the page is currently zoomed.
						val pagePatch = RectF(page.fullBounds)
						if (pagePatch.width() > 0f && pagePatch.height() > 0f) {
							for (quadrant in panelQuadrants(rtlOrder)) {
								val left = (quadrant.left * pagePatch.width()).roundToInt()
								val top = (quadrant.top * pagePatch.height()).roundToInt()
								val right = (quadrant.right * pagePatch.width()).roundToInt()
								val bottom = (quadrant.bottom * pagePatch.height()).roundToInt()
								if (right <= left || bottom <= top) continue
								val bounds = BubbleBounds(left, top, right, bottom)
								val target = Target(pagePatch, bounds, 1f, null)
								pageStops.add(Stop(sources, target, fallback = true))
							}
						}
					}
					result += pageStops
				}
				ensureActive()
				if (generation != scanGeneration ||
					!isCurrentSelection(current) ||
					availableRoom() != expectedRoom ||
					orderedRightToLeft != rtlOrder
				) {
					if (generation == scanGeneration) {
						visible = emptyList()
						lastRoom = null
						job = null
						stops = emptyList()
						updatePositionButton()
					}
					return@launch
				}
				stops = result
				job = null
				val queued = pendingMove
				val entered = entering.takeIf { SystemClock.uptimeMillis() - enteredAt < 3000 && stops.isNotEmpty() } ?: 0
				pendingMove = 0
				entering = 0
				val saved = selectionKey?.let(progressBySelection::get)
				if (saved != null) {
					index = if (saved.completed) stops.size else saved.index.coerceIn(0, stops.size + 1)
					pageCompleted = saved.completed
				} else {
					index = if (entered < 0) stops.size + 1 else 0
					pageCompleted = false
				}
				saveProgress()
				updatePositionButton()
				if (queued != 0) move(queued)
			}
			dismiss()
			return true
		}

		private fun selectionKey(pages: List<Page>): List<PageIdentity>? =
			pages.map { it.identity ?: return null }
	}

	private data class GuideProgress(val index: Int, val completed: Boolean)

	private data class PanelStop(
		val image: SubsamplingScaleImageView,
		val identity: PageIdentity?,
		val ordinal: Int,
		val center: PointF,
		val targetScale: Float,
	)

	private data class PanelProgress(val stopOrdinal: Int, val completed: Boolean)

	private data class PanelRestingState(
		val scale: Float,
		val center: PointF,
		val maxScale: Float,
		val panLimit: Int,
	)

	private data class PanelOriginalState(
		val image: SubsamplingScaleImageView,
		val state: PanelRestingState,
	)

	/** Camera stepping through ML-detected panels on the visible page(s). */
	inner class PanelGuide(
		private val scope: CoroutineScope,
		private val detector: PanelSource,
		private val turn: (Int) -> Unit,
		private val onStep: () -> Unit = {},
		private val rightToLeft: () -> Boolean,
		private val verticalReading: () -> Boolean,
	) : ViewTreeObserver.OnPreDrawListener {

		private val worker = Dispatchers.Default.limitedParallelism(1)
		private var job: Job? = null
		private var preScanJob: Job? = null
		private var scanGeneration = 0L
		private var viewportGeneration = 0L
		private var panelResetGeneration = 0L
		private var visible = emptyList<Page>()
		private var attached = emptyList<Pair<SubsamplingScaleImageView, PageIdentity?>>()
		private var activeSelection: Set<PageIdentity>? = null
		private var stops = emptyList<PanelStop>()
		private val panelCache = HashMap<PageIdentity, List<Panel>>()
		private val resolvedPanels = HashMap<PageIdentity, List<Panel>>()
		private val measuredViewSizes = HashMap<SubsamplingScaleImageView, Pair<Int, Int>>()
		private val restingStates = HashMap<SubsamplingScaleImageView, PanelRestingState>()
		private val originalStates = HashMap<PageIdentity, PanelOriginalState>()
		private val progressByPage = HashMap<PageIdentity, PanelProgress>()
		private val resumeBookmark = PanelResumeBookmark<Set<PageIdentity>>()
		private var orderedRightToLeft: Boolean? = null
		private var index = 0
		private var currentPanelIndex = -1
		private var isPanelActive = false
		private var pendingMove = 0
		private var entering = 0
		private var enteredAt = 0L
		private var focusedImage: SubsamplingScaleImageView? = null
		private var animationGeneration = 0
		private var panelAnimation: ValueAnimator? = null
		private var animationTargets = emptyMap<SubsamplingScaleImageView, PanelRestingState>()
		private val animatingImages = HashSet<SubsamplingScaleImageView>()
		private val observedExitViews = HashSet<ReaderPageImageView>()

		init {
			root.viewTreeObserver.addOnPreDrawListener(this)
		}

		fun close() {
			root.viewTreeObserver.removeOnPreDrawListener(this)
			scanGeneration++
			job?.cancel()
			job = null
			preScanJob?.cancel()
			preScanJob = null
			pendingMove = 0
			animationGeneration++
			panelAnimation?.cancel()
			panelAnimation = null
			animationTargets = emptyMap()
			observedExitViews.forEach { it.onPanelModeExit = null }
			observedExitViews.clear()
			panelCache.clear()
			resolvedPanels.clear()
			measuredViewSizes.clear()
			resumeBookmark.clear()
			orderedRightToLeft = null
			restoreOriginalState()
			progressByPage.clear()
		}

		fun overview() {
			restoreOverview {
				setPanelIndex(0)
			}
		}

		fun step(delta: Int) = move(delta)

		/** True only while a panel close-up or transition is actually active, not merely enabled. */
		fun isSteppingActive(): Boolean =
			isPanelActive || focusedImage != null || animatingImages.isNotEmpty() ||
				panelAnimation != null || pendingMove != 0

		/** Drops order-dependent caches after a reading-direction or title change. */
		fun invalidateOrdering() {
			orderedRightToLeft = rightToLeft()
			scanGeneration++
			job?.cancel()
			job = null
			resetToFullPage()
			panelCache.clear()
			resolvedPanels.clear()
			stops = emptyList()
			progressByPage.clear()
			resumeBookmark.clear()
			activeSelection = null
			visible = emptyList()
			setPanelIndex(0)
			root.invalidate()
		}

		fun onReaderDoubleTap(rawX: Float, rawY: Float) {
			val page = pages().firstOrNull { it.bounds.contains(rawX, rawY) }
				?: scanPages().firstOrNull { it.bounds.contains(rawX, rawY) }
				?: pages().firstOrNull()
				?: return
			attachExitListener(page.image)
			val view = page.image as? ReaderPageImageView ?: return
			val zoomed = view.isZoomedForDoubleTap() || view.isZoomed() ||
				focusedImage === view || view in animatingImages ||
				view.currentCameraScale() > view.defaultCameraScale() + PANEL_SCALE_EPSILON
			if (zoomed) {
				zoomOutToFullPage(view)
				return
			}
			settleAnimationForGesture(view)
			view.onReaderDoubleTap()
		}

		/**
		 * Double-tap zoom-out while panel stepping owns the page. The live pan/drag/fling camera is
		 * settled and locked first, then the regular panel interpolation pipeline animates every
		 * visible page back to its resting full-page viewport. Panel navigation stays enabled and
		 * the active panel bookmark is kept so the next page-turn tap resumes where we left off.
		 */
		private fun zoomOutToFullPage(tapped: ReaderPageImageView) {
			panelResetGeneration++
			val previousFocused = focusedImage
			val animating = animatingImages.toList()
			animationGeneration++
			panelAnimation?.cancel()
			panelAnimation = null
			pendingMove = 0
			preScanJob?.cancel()
			preScanJob = null
			entering = 0
			enteredAt = 0L
			animatingImages.clear()
			val targets = LinkedHashMap<SubsamplingScaleImageView, PanelRestingState>()
			restingStates.forEach { (image, state) -> targets[image] = state }
			(animating + previousFocused + tapped).filterNotNull().forEach { image ->
				if (image in targets) return@forEach
				val resting = originalStates.values.firstOrNull { it.image === image }?.state
					?: (image as? ReaderPageImageView)?.let { view ->
						val scale = view.defaultCameraScale().takeIf { it > 0f }
						val center = view.defaultCameraCenter()
						if (scale != null && center != null) {
							PanelRestingState(scale, center, view.maxScale, view.panLimit)
						} else {
							null
						}
					}
				if (resting != null) targets[image] = resting
			}
			val restingTarget = targets[tapped]
			if (restingTarget == null) {
				val scale = tapped.defaultCameraScale().takeIf { it > 0f }
				val center = tapped.defaultCameraCenter()
				if (scale != null && center != null) {
					targets[tapped] = PanelRestingState(scale, center, tapped.maxScale, tapped.panLimit)
				}
			}
			// Cancel and freeze every live camera before the shared animator reads its start state.
			val affectedViews = LinkedHashSet<ReaderPageImageView>()
			tapped.let(affectedViews::add)
			animating.forEach { (it as? ReaderPageImageView)?.let(affectedViews::add) }
			targets.keys.forEach { (it as? ReaderPageImageView)?.let(affectedViews::add) }
			affectedViews.forEach { view ->
				if (view in targets) {
					view.settleAndLockViewportForGuidedZoomOut()
				} else {
					val resting = restingStates[view]
						?: originalStates.values.firstOrNull { it.image === view }?.state
					if (resting != null) restoreConstraints(view, resting)
					view.endGuidedTransition(false)
					view.resetToDefaultViewport()
				}
			}
			val overviewTargets = targets.map { (image, state) ->
				image to state.copy(
					scale = restingStates[image]?.scale ?: state.scale,
					center = restingStates[image]?.center ?: state.center,
					panLimit = SubsamplingScaleImageView.PAN_LIMIT_INSIDE,
				)
			}
			animateTargets(overviewTargets) {
				setPanelIndex(0)
				focusedImage = null
				progressByPage.clear()
			}
		}

		/**
		 * Stops an in-flight panel move without snapping to its target. Panel interpolation
		 * updates SSIV's camera on every frame, so the displayed camera is already current;
		 * restore constraints and end guided transitions for the interrupted pages.
		 */
		private fun settleAnimationForGesture(tapped: ReaderPageImageView) {
			if (panelAnimation == null && animatingImages.isEmpty()) return
			animationGeneration++
			panelAnimation?.cancel()
			panelAnimation = null
			pendingMove = 0
			val targets = animationTargets
			animationTargets = emptyMap()
			val animating = animatingImages.toList()
			animatingImages.clear()
			val affected = LinkedHashSet<SubsamplingScaleImageView>()
			affected.addAll(targets.keys)
			affected.addAll(animating)
			affected.forEach { image ->
				val target = targets[image]
					?: restingStates[image]
					?: originalStates.values.firstOrNull { it.image === image }?.state
				if (target != null) restoreConstraints(image, target)
			}
			animating.forEach { image ->
				val view = image as? ReaderPageImageView ?: return@forEach
				if (image === tapped) {
					view.endGuidedTransition(image === focusedImage)
				} else {
					view.endGuidedTransition(false)
					view.resetToDefaultViewport()
				}
			}
		}

		private fun setPanelIndex(value: Int) {
			index = value
			currentPanelIndex = if (value in 1..stops.size) value - 1 else -1
			isPanelActive = currentPanelIndex >= 0
			if (isPanelActive) recordPanelBookmark(value)
		}

		private fun bookmarkKey(): Set<PageIdentity>? {
			activeSelection?.takeIf { it.isNotEmpty() }?.let { return it }
			return visible.mapNotNullTo(LinkedHashSet()) { it.identity }.takeIf { it.isNotEmpty() }
		}

		private fun recordPanelBookmark(index: Int) {
			if (index !in 1..stops.size) return
			resumeBookmark.recordActive(bookmarkKey(), index)
		}

		private fun attachExitListener(image: SubsamplingScaleImageView) {
			val view = image as? ReaderPageImageView ?: return
			if (observedExitViews.add(view)) {
				view.onPanelModeExit = { onPageZoomedOutToDefault(view) }
			}
		}

		private fun onPageZoomedOutToDefault(source: ReaderPageImageView) {
			resetToFullPage(source)
		}

		/** Leaving panel mode by zooming out resets the viewport while keeping the panel bookmark. */
		private fun resetToFullPage(source: ReaderPageImageView? = null) {
			panelResetGeneration++
			setPanelIndex(0)
			val previousFocused = focusedImage
			val animationTargetImages = animationTargets.keys.toList()
			animationGeneration++
			animationTargets = emptyMap()
			panelAnimation?.cancel()
			panelAnimation = null
			preScanJob?.cancel()
			preScanJob = null
			pendingMove = 0
			entering = 0
			enteredAt = 0L
			val affected = LinkedHashSet<SubsamplingScaleImageView>()
			affected.addAll(animatingImages)
			affected.addAll(animationTargetImages)
			previousFocused?.let(affected::add)
			source?.let(affected::add)
			animatingImages.clear()
			affected.forEach { image ->
				val resting = restingStates[image]
					?: originalStates.values.firstOrNull { it.image === image }?.state
				if (resting != null) restoreConstraints(image, resting)
				// The view that reported the exit has already restored its own camera.
				if (image !== source) (image as? ReaderPageImageView)?.resetToDefaultViewport()
			}
			focusedImage = null
			progressByPage.clear()
		}

		private fun restoreOverview(onComplete: () -> Unit = {}) {
			val targets = restingStates.map { it.key to it.value }
			animateTargets(targets) {
				focusedImage = null
				onComplete()
			}
		}

		private fun restoreOriginalState() {
			animateTargets(originalStates.values.map { it.image to it.state }) {
				focusedImage = null
			}
		}

		private fun restoreConstraints(image: SubsamplingScaleImageView, resting: PanelRestingState) {
			image.maxScale = resting.maxScale
			image.panLimit = resting.panLimit
		}

		private fun move(delta: Int) {
			onStep()
			animatingImages.removeAll { !it.isShown }
			if (job?.isActive == true || animatingImages.isNotEmpty() || visible.isEmpty()) {
				pendingMove = delta
				return
			}
			if (!isCurrentSelection(visible)) return
			pendingMove = 0
			if (stops.isEmpty()) {
				// Never advance/complete an empty stop list: that would turn the page on the
				// second forward tap instead of stepping the quadrant fallback.
				setPanelIndex(0)
				if (visible.isNotEmpty()) {
					launchScan(visible, resetCamera = false, preserveIndex = true)
				}
				return
			}
			if (index == 0) {
				val resumed = resumeBookmark.consumeForPageTurn(
					pageKey = bookmarkKey(),
					fromOverview = true,
					delta = delta,
					validIndices = 1..stops.size,
				)
				if (resumed != null) {
					if (focusPanel(resumed, recordBookmark = true)) return
					// The target view cannot be focused yet; keep the bookmark for the next tap.
					resumeBookmark.recordActive(bookmarkKey(), resumed)
				}
			}
			val lastSlot = stops.size + 1
			var next = index + delta
			// Skip candidate stops whose camera is already on screen. The explicit overview /
			// end slots (0 and lastSlot) are always kept so zooming fully out still works.
			while (next in 1..stops.size && isNoOpStop(stops[next - 1])) {
				next += delta
			}
			if (next < 0 || next > lastSlot) {
				resumeBookmark.onPanelsCompleted()
				if (index != lastSlot) restoreOverview()
				setPanelIndex(0)
				entering = delta
				enteredAt = SystemClock.uptimeMillis()
				turn(delta)
				return
			}
			if (next == 0 || next == lastSlot) {
				if (next == lastSlot) resumeBookmark.onPanelsCompleted()
				restoreOverview {
					setPanelIndex(next)
					visible.mapNotNull { it.identity }.forEach { identity ->
						progressByPage[identity] = if (next == 0) {
							PanelProgress(0, completed = false)
						} else {
							val lastOrdinal = stops.filter { it.identity == identity }.maxOfOrNull { it.ordinal } ?: 0
							PanelProgress(lastOrdinal, completed = true)
						}
					}
				}
				return
			}
			focusPanel(next, recordBookmark = true)
		}

		private fun focusPanel(next: Int, recordBookmark: Boolean): Boolean {
			val stop = stops[next - 1]
			if (!stop.image.isReady || !stop.image.isShown) return false
			setPanelIndex(next)
			if (recordBookmark) recordPanelBookmark(next)
			stop.identity?.let { progressByPage[it] = PanelProgress(stop.ordinal, completed = false) }
			val maxScale = maxOf(restingStates[stop.image]?.maxScale ?: stop.image.maxScale, stop.targetScale)
			val targets = ArrayList<Pair<SubsamplingScaleImageView, PanelRestingState>>(2)
			focusedImage?.takeIf { it !== stop.image }?.let { previous ->
				restingStates[previous]?.let { targets.add(previous to it) }
			}
			targets.add(
				stop.image to PanelRestingState(
					stop.targetScale,
					stop.center,
					maxScale,
					SubsamplingScaleImageView.PAN_LIMIT_OUTSIDE,
				),
			)
			focusedImage = stop.image
			animateTargets(targets) {}
			return true
		}

		private fun isNoOpStop(stop: PanelStop): Boolean {
			val focused = focusedImage
			if (focused != null && focused !== stop.image) return false
			if (!stop.image.isReady || !stop.image.isShown) return true
			val currentScale = cameraScaleOf(stop.image)
			val currentCenter = cameraCenterOf(stop.image) ?: return false
			return abs(currentScale - stop.targetScale) <= PANEL_SCALE_EPSILON &&
				abs(currentCenter.x - stop.center.x) <= PANEL_CENTER_EPSILON &&
				abs(currentCenter.y - stop.center.y) <= PANEL_CENTER_EPSILON
		}

		private fun isOverviewNoOp(stop: PanelStop, resting: PanelRestingState?): Boolean {
			if (resting == null) return false
			return abs(resting.scale - stop.targetScale) <= PANEL_SCALE_EPSILON &&
				abs(resting.center.x - stop.center.x) <= PANEL_CENTER_EPSILON &&
				abs(resting.center.y - stop.center.y) <= PANEL_CENTER_EPSILON
		}

		private fun cameraScaleOf(image: SubsamplingScaleImageView): Float {
			return (image as? ReaderPageImageView)?.currentCameraScale()
				?: image.scale.takeIf { it > 0f }
				?: 1f
		}

		private fun cameraCenterOf(image: SubsamplingScaleImageView): PointF? {
			return (image as? ReaderPageImageView)?.currentCameraCenter()
				?: image.getCenter()?.let(::PointF)
		}

		private fun applyCameraTarget(image: SubsamplingScaleImageView, target: PanelRestingState) {
			setCamera(image, target.scale, target.center)
		}

		private fun setCamera(image: SubsamplingScaleImageView, scale: Float, center: PointF) {
			val view = image as? ReaderPageImageView
			if (view != null) {
				view.setPanelCamera(scale, center)
			} else {
				image.setScaleAndCenter(scale, PointF(center))
			}
		}

		private fun animateTargets(
			targets: List<Pair<SubsamplingScaleImageView, PanelRestingState>>,
			onComplete: () -> Unit,
		) {
			val targetByImage = LinkedHashMap<SubsamplingScaleImageView, PanelRestingState>()
			targets.forEach { (image, target) -> targetByImage[image] = target }
			val generation = ++animationGeneration
			panelAnimation?.cancel()
			panelAnimation = null
			animatingImages.removeAll { !it.isShown }
			animatingImages.toList().forEach { image ->
				if (image !in targetByImage) {
					val resting = restingStates[image]
						?: originalStates.values.firstOrNull { it.image === image }?.state
					if (resting != null) targetByImage[image] = resting
					else animatingImages.remove(image)
				}
			}
			animationTargets = targetByImage.toMap()
			val pending = targetByImage.filter { (image, target) ->
				if (!image.isReady || !image.isShown) return@filter false
				val center = cameraCenterOf(image)
				val atTarget = abs(cameraScaleOf(image) - target.scale) <= PANEL_SCALE_EPSILON &&
					center != null &&
					abs(center.x - target.center.x) <= PANEL_CENTER_EPSILON &&
					abs(center.y - target.center.y) <= PANEL_CENTER_EPSILON
				image in animatingImages || !atTarget
			}

			data class CameraMotion(
				val image: SubsamplingScaleImageView,
				val target: PanelRestingState,
				val startScale: Float,
				val startCenter: PointF,
			)

			val motions = pending.map { (image, target) ->
				CameraMotion(
					image = image,
					target = target,
					startScale = cameraScaleOf(image),
					startCenter = cameraCenterOf(image) ?: PointF(target.center),
				)
			}

			fun complete() {
				if (generation != animationGeneration) return
				targetByImage.forEach { (image, target) ->
					restoreConstraints(image, target)
					if (image.isReady && image.isShown) {
						applyCameraTarget(image, target)
					}
				}
				targetByImage.keys.forEach(animatingImages::remove)
				panelAnimation = null
				animationTargets = emptyMap()
				onComplete()
				targetByImage.keys.forEach { image ->
					(image as? ReaderPageImageView)?.endGuidedTransition(image === focusedImage)
				}
				val queued = pendingMove
				pendingMove = 0
				if (queued != 0) move(queued)
			}
			if (motions.isEmpty()) {
				complete()
				return
			}
			motions.forEach { motion ->
				val image = motion.image
				image.maxScale = maxOf(image.maxScale, motion.target.maxScale, motion.target.scale, motion.startScale)
				image.panLimit = SubsamplingScaleImageView.PAN_LIMIT_OUTSIDE
				(image as? ReaderPageImageView)?.beginGuidedTransition()
				animatingImages.add(image)
			}
			val animator = ValueAnimator.ofFloat(0f, 1f).apply {
				duration = 360
				interpolator = FastOutSlowInInterpolator()
				addUpdateListener { valueAnimator ->
					val fraction = valueAnimator.animatedValue as Float
					motions.forEach { motion ->
						val scale = motion.startScale + (motion.target.scale - motion.startScale) * fraction
						val center = PointF(
							motion.startCenter.x + (motion.target.center.x - motion.startCenter.x) * fraction,
							motion.startCenter.y + (motion.target.center.y - motion.startCenter.y) * fraction,
						)
						val image = motion.image
						setCamera(image, scale, center)
					}
				}
				addListener(object : AnimatorListenerAdapter() {
					override fun onAnimationEnd(animation: Animator) = complete()
				})
			}
			panelAnimation = animator
			animator.start()
		}

		private fun measuredSizeOf(image: SubsamplingScaleImageView): Pair<Int, Int>? {
			val width = image.width
			val height = image.height
			return if (width > 0 && height > 0) width to height else null
		}

		private fun updateMeasuredViewSizes(images: Collection<SubsamplingScaleImageView>): Boolean {
			var changed = false
			for (image in images) {
				val size = measuredSizeOf(image) ?: continue
				val previous = measuredViewSizes.put(image, size)
				if (previous != null && previous != size) changed = true
			}
			return changed
		}

		private fun shownSourceSize(image: SubsamplingScaleImageView): Pair<Float, Float> {
			val rotated = image.orientation == SubsamplingScaleImageView.ORIENTATION_90 ||
				image.orientation == SubsamplingScaleImageView.ORIENTATION_270
			val width = (if (rotated) image.sHeight else image.sWidth).toFloat()
			val height = (if (rotated) image.sWidth else image.sHeight).toFloat()
			return width to height
		}

		private fun restingStateFor(
			image: SubsamplingScaleImageView,
			measured: Pair<Int, Int>,
			constraints: PanelRestingState? = null,
		): PanelRestingState {
			val (shownWidth, shownHeight) = shownSourceSize(image)
			val (viewWidth, viewHeight) = measured
			val fitScale = if (shownWidth > 0f && shownHeight > 0f) {
				minOf(viewWidth / shownWidth, viewHeight / shownHeight)
			} else {
				1f
			}
			val fitWidthScale = if (shownWidth > 0f) viewWidth / shownWidth else fitScale
			val fitHeightScale = if (shownHeight > 0f) viewHeight / shownHeight else fitScale
			val customMode = image.minimumScaleType == SubsamplingScaleImageView.SCALE_TYPE_CUSTOM
			val defaultCenter = (image as? ReaderPageImageView)?.defaultCameraCenter()
			val fitWidthMode = customMode && defaultCenter != null &&
				abs(defaultCenter.y) <= PANEL_CENTER_EPSILON &&
				abs(defaultCenter.x - shownWidth / 2f) <= PANEL_CENTER_EPSILON
			val fitHeightMode = customMode && !fitWidthMode && defaultCenter != null &&
				(abs(defaultCenter.x) <= PANEL_CENTER_EPSILON ||
					abs(defaultCenter.x - shownWidth) <= PANEL_CENTER_EPSILON) &&
				abs(defaultCenter.y - shownHeight / 2f) <= PANEL_CENTER_EPSILON
			val restScale: Float
			val restCenter: PointF
			when {
				fitWidthMode -> {
					// Recompute custom fit modes against the new measured view instead of reusing a
					// stale minScale from the previous display size or clamping to defaultScale.
					restScale = fitWidthScale
					restCenter = PointF(shownWidth / 2f, 0f)
					if (image.minScale != restScale) image.minScale = restScale
				}

				fitHeightMode -> {
					restScale = fitHeightScale
					restCenter = PointF(
						if (defaultCenter.x > shownWidth / 2f) shownWidth else 0f,
						shownHeight / 2f,
					)
					if (image.minScale != restScale) image.minScale = restScale
				}

				else -> {
					val minScale = if (customMode) {
						image.minScale.takeIf { it > 0f } ?: fitScale
					} else {
						fitScale
					}
					restScale = maxOf(fitScale, minScale)
					// Non-custom resting centers are already configured per page (centered fit
					// or the seam-aligned halves of a double-page spread); keep them.
					restCenter = defaultCenter ?: PointF(shownWidth / 2f, shownHeight / 2f)
					if (customMode && image.minScale != restScale) image.minScale = restScale
				}
			}
			return PanelRestingState(
				scale = restScale,
				center = restCenter,
				maxScale = constraints?.maxScale ?: image.maxScale,
				panLimit = constraints?.panLimit ?: image.panLimit,
			)
		}

		private fun onViewportSizeChanged(current: List<Page>) {
			if (panelAnimation != null || animatingImages.isNotEmpty()) {
				animationGeneration++
				panelAnimation?.cancel()
				panelAnimation = null
				animationTargets = emptyMap()
				val animating = animatingImages.toList()
				animatingImages.clear()
				animating.forEach { image ->
					val resting = restingStates[image]
					if (resting != null) restoreConstraints(image, resting)
					(image as? ReaderPageImageView)?.endGuidedTransition(image === focusedImage)
				}
			}
			val images = LinkedHashSet<SubsamplingScaleImageView>()
			images.addAll(attached.map { it.first })
			images.addAll(visible.map { it.image })
			images.addAll(restingStates.keys)
			for (image in images) {
				val measured = measuredSizeOf(image) ?: continue
				measuredViewSizes[image] = measured
				val previous = restingStates[image]
				val resting = restingStateFor(image, measured, previous)
				restingStates[image] = resting
				(image as? ReaderPageImageView)?.updateDefaultScaleAndCenter(resting.scale, resting.center)
			}
			fun resetToResting(except: SubsamplingScaleImageView? = null) {
				for (image in images) {
					if (image === except) continue
					val resting = restingStates[image] ?: continue
					restoreConstraints(image, resting)
					val view = image as? ReaderPageImageView
					if (view != null) {
						view.endGuidedTransition(false)
						view.resetToDefaultViewport()
						restoreConstraints(image, resting)
					} else if (image.isReady && image.isShown) {
						image.setScaleAndCenter(resting.scale, PointF(resting.center))
					}
				}
				if (except == null) focusedImage = null
			}
			viewportGeneration++
			val scanWasRunning = job?.isActive == true
			job?.cancel()
			job = null
			preScanJob?.cancel()
			preScanJob = null

			val rtl = rightToLeft()
			orderedRightToLeft = rtl
			val orderedPages = (if (current.isNotEmpty()) current else visible)
				.sortedBy { if (rtl) -it.fullBounds.centerX() else it.fullBounds.centerX() }
			val rebuilt = ArrayList<PanelStop>()
			var missingPanels = false
			for (page in orderedPages) {
				val identity = page.identity ?: continue
				val measured = measuredSizeOf(page.image) ?: continue
				val panels = resolvedPanels[identity] ?: run {
					missingPanels = true
					panelQuadrants(rtl)
				}
				rebuilt += effectivePanelStops(
					page = page,
					panels = panels,
					measured = measured,
					resting = restingStates[page.image],
					rtl = rtl,
				)
			}
			if (rebuilt.isEmpty()) {
				stops = emptyList()
				setPanelIndex(0)
				resetToResting()
				if (orderedPages.isNotEmpty()) {
					launchScan(current, resetCamera = false, preserveIndex = true)
				}
				return
			}
			val previousActive = if (index in 1..stops.size) {
				stops.getOrNull(index - 1)?.let { it.identity to it.ordinal }
			} else {
				null
			}
			stops = rebuilt
			val newIndex = if (previousActive != null) {
				val matched = rebuilt.indexOfFirst {
					it.identity == previousActive.first && it.ordinal == previousActive.second
				}
				if (matched >= 0) matched + 1 else 0
			} else {
				index.coerceIn(0, stops.size + 1)
			}
			setPanelIndex(newIndex)
			if (previousActive != null && newIndex in 1..stops.size) recordPanelBookmark(newIndex)
			val activeStop = if (newIndex in 1..stops.size) stops[newIndex - 1] else null
			val activeImage = activeStop?.image?.takeIf { it.isReady && it.isShown }
			if (activeStop != null && activeImage != null) {
				resetToResting(except = activeImage)
				val resting = restingStates[activeImage]
				activeImage.maxScale = maxOf(resting?.maxScale ?: activeImage.maxScale, activeStop.targetScale)
				activeImage.panLimit = SubsamplingScaleImageView.PAN_LIMIT_OUTSIDE
				focusedImage = activeImage
				setCamera(activeImage, activeStop.targetScale, activeStop.center)
				(activeImage as? ReaderPageImageView)?.endGuidedTransition(true)
			} else {
				resetToResting()
			}
			if (missingPanels || scanWasRunning) {
				launchScan(current, resetCamera = false, preserveIndex = true)
			}
		}

		private fun launchScan(current: List<Page>, resetCamera: Boolean, preserveIndex: Boolean) {
			job?.cancel()
			preScanJob?.cancel()
			preScanJob = null
			val generation = ++scanGeneration
			val viewportToken = viewportGeneration
			val resetToken = panelResetGeneration
			val rtl = rightToLeft()
			orderedRightToLeft = rtl
			job = scope.launch {
				val images = current.mapTo(HashSet()) { it.image }
				for (page in current) {
					ensureActive()
					if (generation != scanGeneration || viewportToken != viewportGeneration ||
						!isCurrentSelection(current)
					) return@launch
					val image = page.image
					val center = image.getCenter() ?: continue
					val identity = page.identity ?: continue
					originalStates.entries.removeAll { (pageIdentity, state) ->
						state.image === image && pageIdentity != identity
					}
					if (originalStates[identity]?.image !== image) {
						originalStates[identity] = PanelOriginalState(
							image,
							PanelRestingState(page.imageScale, center, image.maxScale, image.panLimit),
						)
					}
					val measured = measuredSizeOf(image) ?: continue
					measuredViewSizes[image] = measured
					val resting = restingStateFor(image, measured)
					(image as? ReaderPageImageView)?.updateDefaultScaleAndCenter(resting.scale, resting.center)
					restingStates[image] = resting
					if (resetCamera && resetToken == panelResetGeneration) {
						setCamera(image, resting.scale, resting.center)
					}
				}
				ensureActive()
				delay(160)
				ensureActive()
				val result = ArrayList<PanelStop>()
				val readingPages = pages()
					.filter { it.image in images }
					.sortedBy { if (rtl) -it.bounds.centerX() else it.bounds.centerX() }
				val scannablePages = readingPages.filter {
					it.bounds == it.fullBounds && it.bounds.width() >= 50f && it.bounds.height() >= 30f
				}
				for (page in readingPages) {
					ensureActive()
					if (generation != scanGeneration || viewportToken != viewportGeneration ||
						orderedRightToLeft != rtl || !isCurrentSelection(current)
					) return@launch
					val image = page.image
					val measured = measuredSizeOf(image) ?: continue
					measuredViewSizes[image] = measured
					val previous = restingStates[image]
					val resting = restingStateFor(
						image = image,
						measured = measured,
						constraints = if (preserveIndex) previous else null,
					)
					restingStates[image] = resting
					(image as? ReaderPageImageView)?.updateDefaultScaleAndCenter(resting.scale, resting.center)
					val scannable = page in scannablePages
					val rawPanels = if (scannable) {
						page.identity?.let(panelCache::remove) ?: scanPanels(page, rtl)
					} else {
						null
					}
					ensureActive()
					if (generation != scanGeneration || viewportToken != viewportGeneration ||
						orderedRightToLeft != rtl || !isCurrentSelection(current)
					) return@launch
					val hasSpeechBubbles = rawPanels != null &&
						PanelPipeline.needsSpeechBubbleCheck(rawPanels) &&
						scanSpeechBubbles(page, rtl) == true
					ensureActive()
					if (generation != scanGeneration || viewportToken != viewportGeneration ||
						orderedRightToLeft != rtl || !isCurrentSelection(current)
					) return@launch
					val panels = PanelPipeline.resolveReaderPanels(rawPanels, hasSpeechBubbles, rtl)
					page.identity?.let { resolvedPanels[it] = panels }
					result += effectivePanelStops(
						page = page,
						panels = panels,
						measured = measured,
						resting = resting,
						rtl = rtl,
					)
				}
				ensureActive()
				if (!isCurrentSelection(current) || generation != scanGeneration ||
					viewportToken != viewportGeneration || orderedRightToLeft != rightToLeft()
				) return@launch
				if (result.isEmpty()) {
					job = null
					if (preserveIndex) {
						val queued = pendingMove
						pendingMove = 0
						if (queued != 0 && stops.isNotEmpty()) move(queued)
					}
					return@launch
				}
				if (preserveIndex) {
					val queued = pendingMove
					val previousIndex = index
					val previousStops = stops
					pendingMove = 0
					stops = result
					val mappedIndex = when {
						previousIndex in 1..previousStops.size -> {
							val previous = previousStops[previousIndex - 1]
							val matched = result.indexOfFirst { stop ->
								stop.identity == previous.identity &&
									stop.ordinal == previous.ordinal &&
									abs(stop.center.x - previous.center.x) <= PANEL_CENTER_EPSILON &&
									abs(stop.center.y - previous.center.y) <= PANEL_CENTER_EPSILON &&
									abs(stop.targetScale - previous.targetScale) <= PANEL_SCALE_EPSILON
							}
							if (matched >= 0) matched + 1 else 0
						}
						previousIndex == previousStops.size + 1 -> stops.size + 1
						else -> 0
					}
					job = null
					setPanelIndex(mappedIndex)
					if (previousIndex in 1..previousStops.size && mappedIndex == 0) {
						restoreOverview()
					}
					if (queued != 0) move(queued)
				} else {
					stops = result
					job = null
					val resetDuringScan = resetToken != panelResetGeneration
					val queued = pendingMove
					val identities = scannablePages.mapNotNull { it.identity }
					val enterAtEnd = !resetDuringScan && entering < 0 &&
						SystemClock.uptimeMillis() - enteredAt < 3000 &&
						stops.isNotEmpty() &&
						identities.all { progressByPage[it] == null }
					pendingMove = 0
					entering = 0
					setPanelIndex(
						when {
							resetDuringScan -> 0
							enterAtEnd -> stops.size + 1
							identities.isNotEmpty() && identities.all { progressByPage[it]?.completed == true } ->
								stops.size + 1
							else -> stops.indexOfLast { stop ->
								stop.identity?.let { identity ->
									val progress = progressByPage[identity]
									progress != null && !progress.completed && progress.stopOrdinal >= stop.ordinal
								} == true
							} + 1
						},
					)
					if (queued != 0) move(queued)
				}
				val preScanGeneration = generation
				preScanJob = scope.launch {
					preScanNextAdjacent(scannablePages, rtl, preScanGeneration)
					preScanJob = null
				}
			}
		}

		override fun onPreDraw(): Boolean {
			val currentDirection = rightToLeft()
			if (orderedRightToLeft != null && orderedRightToLeft != currentDirection) {
				invalidateOrdering()
				return true
			}
			val current = pages()
			val nextAttached = scanPages().map { it.image to it.identity }
			val nextAttachedImages = nextAttached.mapTo(HashSet()) { it.first }
			observedExitViews.removeAll { view ->
				if (view in nextAttachedImages) return@removeAll false
				view.onPanelModeExit = null
				true
			}
			nextAttached.forEach { (image, _) -> attachExitListener(image) }
			val nextSelection = activePages() ?: return true
			resumeBookmark.onPageShown(nextSelection)
			originalStates.entries.removeAll { (identity, state) ->
				state.image.readerPageIdentity() != identity
			}
			val viewSizeChanged = updateMeasuredViewSizes(nextAttachedImages)

			if (nextSelection == activeSelection) {
				if (nextAttached != attached) {
					// Layout/inset/overlay changes can attach or detach page views without changing
					// the selected page. Keep the panel index and camera, refreshing only structures.
					attached = nextAttached
					visible = current
					if (viewSizeChanged) onViewportSizeChanged(current)
					val missingStops = current.any { page ->
						page.identity in nextSelection && stops.none { it.image === page.image }
					}
					if (missingStops && current.isNotEmpty() && job?.isActive != true) {
						launchScan(current, resetCamera = false, preserveIndex = true)
					}
				} else if (viewSizeChanged) {
					onViewportSizeChanged(current)
				}
				return true
			}

			animationGeneration++
			panelAnimation?.cancel()
			panelAnimation = null
			animationTargets = emptyMap()
			val previousAnimating = animatingImages.toList()
			animatingImages.clear()
			previousAnimating.forEach { image ->
				if (nextAttached.none { it.first === image }) {
					(image as? ReaderPageImageView)?.resetToDefaultViewport()
				}
			}
			val nextIdentities = nextAttached.toMap()
			attached.forEach { (image, identity) ->
				if (nextIdentities[image] != identity || identity != null && identity !in nextSelection) {
					(image as? ReaderPageImageView)?.resetToDefaultViewport()
				}
			}
			nextAttached.forEach { (image, identity) ->
				if (identity != null && identity in nextSelection) {
					(image as? ReaderPageImageView)?.resetToDefaultViewport()
				}
			}
			focusedImage = null
			visible = current
			attached = nextAttached
			activeSelection = nextSelection
			preScanJob?.cancel()
			preScanJob = null
			pendingMove = 0
			stops = emptyList()
			setPanelIndex(0)
			restingStates.clear()
			launchScan(current, resetCamera = true, preserveIndex = false)
			return true
		}

		private suspend fun scanPanels(page: Page, rtl: Boolean): List<Panel>? {
			val patch = RectF(page.fullBounds)
			if (patch.width() < 50f || patch.height() < 30f) return null
			val scale = minOf(1280f / patch.width(), 1280f / patch.height())
			val width = ceil(patch.width() * scale).toInt()
			val height = ceil(patch.height() * scale).toInt()
			val pixels = try {
				listOf(page).sample(patch, scale, width, height)
			} catch (e: CancellationException) {
				throw e
			} catch (_: Throwable) {
				null
			} ?: return null
			if (width <= 0 || height <= 0) return null
			val bitmap = try {
				Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
			} catch (e: CancellationException) {
				throw e
			} catch (_: Throwable) {
				return null
			}
			return try {
				bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
				withContext(worker) {
					try {
						detector.detect(bitmap, rtl)
					} catch (e: CancellationException) {
						throw e
					} catch (_: Throwable) {
						null
					}
				}
			} finally {
				bitmap.recycle()
			}
		}

		private suspend fun scanSpeechBubbles(page: Page, rtl: Boolean): Boolean? {
			val patch = RectF(page.fullBounds)
			if (patch.width() < 50f || patch.height() < 30f) return null
			val scale = minOf(1280f / patch.width(), 1280f / patch.height())
			val width = ceil(patch.width() * scale).toInt()
			val height = ceil(patch.height() * scale).toInt()
			if (width <= 0 || height <= 0) return null
			val pixels = try {
				listOf(page).sample(patch, scale, width, height)
			} catch (e: CancellationException) {
				throw e
			} catch (_: Throwable) {
				null
			} ?: return null
			return try {
				withContext(worker) {
					GuidedPage(pixels, width, height).scan(
						order = if (rtl) BubbleOrder.RTL else BubbleOrder.LTR,
						fits = { it.width < width * 0.92f && it.height < 1200 },
						memory = LetterBank(),
					) {
						ensureActive()
					}.isNotEmpty()
				}
			} catch (e: CancellationException) {
				throw e
			} catch (_: Throwable) {
				null
			}
		}

		private fun effectivePanelStops(
			page: Page,
			panels: List<Panel>,
			measured: Pair<Int, Int>,
			resting: PanelRestingState?,
			rtl: Boolean,
		): List<PanelStop> {
			val direct = page.toPanelStops(panels, measured)
			val collapsed = collapsesToTwoTapPageTurn(direct.size) { index ->
				isOverviewNoOp(direct[index], resting)
			}
			if (direct.isNotEmpty() && !collapsed) return direct
			// Empty, collapsed, or all no-op detections must not reduce stepping to a two-tap
			// page turn. Use all four quadrants in the active reading direction instead.
			return page.toPanelStops(panelQuadrants(rtl), measured)
		}

		private fun Page.toPanelStops(panels: List<Panel>, measured: Pair<Int, Int>): List<PanelStop> {
			val result = ArrayList<PanelStop>(panels.size)
			val (shownWidth, shownHeight) = shownSourceSize(image)
			if (shownWidth <= 0f || shownHeight <= 0f) return result
			val (viewWidth, viewHeight) = measured
			var ordinal = 0
			for (panel in panels) {
				if (panel.width <= 0f || panel.height <= 0f) continue
				val panelWidth = panel.width * shownWidth
				val panelHeight = panel.height * shownHeight
				if (panelWidth < 1f || panelHeight < 1f) continue
				val sourceCenter = PointF(panel.centerX * shownWidth, panel.centerY * shownHeight)
				val targetScale = panelTargetScale(
					panel = panel,
					sourceWidth = shownWidth,
					sourceHeight = shownHeight,
					viewWidth = viewWidth.toFloat(),
					viewHeight = viewHeight.toFloat(),
					minScale = 0f,
				)
				ordinal++
				result += PanelStop(image, identity, ordinal, sourceCenter, targetScale)
			}
			return result
		}

		private suspend fun preScanNextAdjacent(current: List<Page>, rtl: Boolean, generation: Long) {
			if (generation != scanGeneration || orderedRightToLeft != rtl) return
			val nextPage = findNextAdjacent(current) ?: return
			val identity = nextPage.identity ?: return
			if (identity in panelCache || !isAtOverviewScale(nextPage)) return
			val panels = scanPanels(nextPage, rtl) ?: return
			if (generation == scanGeneration && orderedRightToLeft == rtl &&
				nextPage.image.isShown && nextPage.image.readerPageIdentity() == identity
			) {
				panelCache[identity] = panels
			}
		}

		private fun findNextAdjacent(current: List<Page>): Page? {
			if (current.isEmpty()) return null
			val visibleImages = current.mapTo(HashSet()) { it.image }
			val vertical = verticalReading()
			val edge = when {
				vertical -> current.maxOf { it.fullBounds.bottom }
				rightToLeft() -> current.minOf { it.fullBounds.left }
				else -> current.maxOf { it.fullBounds.right }
			}
			return scanPages()
				.filter { it.image !in visibleImages && it.identity != null }
				.mapNotNull { page ->
					val isForward = when {
						vertical -> page.fullBounds.centerY() > current.maxOf { it.fullBounds.centerY() }
						rightToLeft() -> page.fullBounds.centerX() < current.minOf { it.fullBounds.centerX() }
						else -> page.fullBounds.centerX() > current.maxOf { it.fullBounds.centerX() }
					}
					if (!isForward) return@mapNotNull null
					val distance = when {
						vertical -> page.fullBounds.top - edge
						rightToLeft() -> edge - page.fullBounds.right
						else -> page.fullBounds.left - edge
					}
					abs(distance) to page
				}
				.minByOrNull { it.first }
				?.second
		}

		private fun isAtOverviewScale(page: Page): Boolean {
			val image = page.image
			if (image.minScale <= 0f || image.scale > image.minScale * 1.02f) return false
			val viewBounds = RectF(
				page.left.toFloat(),
				page.top.toFloat(),
				page.left + image.width * page.scale,
				page.top + image.height * page.scale,
			)
			return viewBounds.contains(page.fullBounds)
		}
	}

	suspend fun show(
		rawX: Float,
		rawY: Float,
		showAt: Long,
		zoomLevel: Int,
		expectedPage: PageIdentity,
	): BubbleZoomResult {
		val pages = pages()
		val page = pages.firstOrNull {
			it.identity == expectedPage && it.bounds.contains(rawX, rawY)
		} ?: return BubbleZoomResult.MISS
		val center = page.image.getCenter()
		// A webtoon balloon can straddle two image files. A two-page spread cannot.
		val sources = if (page.image is WebtoonImageView) pages else listOf(page)
		val viewport = RectF(page.bounds)
		for (source in sources) viewport.union(source.bounds)
		if (viewport.width() < 50) return BubbleZoomResult.MISS
		val density = root.resources.displayMetrics.density
		val room = room() ?: return BubbleZoomResult.MISS

		var clipped = false
		var hasInk = false
		var retryDetail = false
		suspend fun sample(
			radiusFraction: Float, resolution: Float, wide: Boolean = false, padEdges: Boolean = false,
			centerX: Float = rawX, centerY: Float = rawY,
		): Target? {
			val radius = viewport.width() * radiusFraction
			val scale = resolution / viewport.width()
			// Anchor sampling to the page. Shifting the grid with the tap can erase a
			// narrow join on one tap and leave it intact on the next.
			val left = viewport.left + floor((centerX - radius - viewport.left) * scale) / scale
			val top = viewport.top + floor((centerY - radius - viewport.top) * scale) / scale
			val patch = RectF(left, top, centerX + radius, centerY + radius)
			// Leave a transparent pixel beyond the page. A balloon ending there is
			// complete, so we can keep the fine lettering from the first sample.
			val pad = if (padEdges) 1f / scale else 0f
			patch.intersect(viewport.left - pad, viewport.top - pad, viewport.right + pad, viewport.bottom + pad)
			val w = ceil(patch.width() * scale).toInt()
			val h = ceil(patch.height() * scale).toInt()
			val pixels = sources.sample(patch, scale, w, h) ?: return null
			val tapRadius = (24 * density * scale).roundToInt()
			val detector = SpeechBubbleDetector(pixels, w, h)
			detector.pageBounds = BubbleBounds(
				((viewport.left - patch.left) * scale).roundToInt(), ((viewport.top - patch.top) * scale).roundToInt(),
				((viewport.right - patch.left) * scale).roundToInt(), ((viewport.bottom - patch.top) * scale).roundToInt(),
			)
			val result = withContext(Dispatchers.Default) {
				val x = ((rawX - patch.left) * scale).toInt()
				val y = ((rawY - patch.top) * scale).toInt()
				detector.find(x, y, wide, tapRadius)
			}
			clipped = detector.clipped
			hasInk = detector.hasInk
			retryDetail = detector.retryDetail
			return result?.let { Target(patch, it, scale) }
		}

		// Last resort: the Guided Reading scan of the whole view also finds balloons that touch a gutter or
		// have no outline. Only the stop under the finger counts.
		suspend fun guided(): Target? {
			val scale = minOf((if (viewport.width() > viewport.height()) 1200f else 760f) / viewport.width(), 1620f / viewport.height())
			val w = ceil(viewport.width() * scale).toInt()
			val h = ceil(viewport.height() * scale).toInt()
			val pixels = sources.sample(viewport, scale, w, h) ?: return null
			val x = ((rawX - viewport.left) * scale).toInt()
			val y = ((rawY - viewport.top) * scale).toInt()
			val order = if (isRightToLeft()) BubbleOrder.RTL else BubbleOrder.LTR
			val hit = withContext(Dispatchers.Default) {
				GuidedPage(pixels, w, h).scan(order, { it.width < w * .92 && it.height < 1200 }, LetterBank())
			}.firstOrNull { it.includes(x, y) } ?: return null
			return Target(RectF(viewport).apply { offset(hit.x / scale, hit.y / scale) }, hit.bubble, scale)
		}

		val first = sample(0.33f, 760f, padEdges = true)
		val found = first ?: when {
			clipped -> sample(0.71f, 450f, wide = true)
			retryDetail -> sample(0.25f, 1240f)
			hasInk -> sample(0.19f, 1240f)
			else -> null
		} ?: guided() ?: return BubbleZoomResult.MISS
		// Centre the retry on the balloon so a hold near one end can still
		// include the other. Small, complete first hits already have room.
		val foundBubble = found.bubble ?: return BubbleZoomResult.MISS
		val box = foundBubble.bounds
		val target = if (first == null || clipped || retryDetail ||
			maxOf(box.width, box.height) >= viewport.width() * found.scale * 0.33f
		) {
			sample(
				0.42f, 760f, padEdges = true,
				centerX = found.patch.left + (box.left + box.right) / (2 * found.scale),
				centerY = found.patch.top + (box.top + box.bottom) / (2 * found.scale),
			)?.takeIf {
				(it.bubble?.bodies ?: 0) >= foundBubble.bodies && it.fit(room) >= 1.1f
			} ?: found
		} else found
		// Count detection time toward the hold. A slow result can open immediately.
		delay(showAt - SystemClock.uptimeMillis())
		if (!page.image.isShown || page.image.getCenter() != center ||
			page.image.visiblePage() != page || activePages()?.contains(expectedPage) != true
		) {
			return BubbleZoomResult.DETECTED
		}
		return if (enlarge(sources, target, page, center, room, zoomLevel)) {
			BubbleZoomResult.OPENED
		} else {
			BubbleZoomResult.DETECTED
		}
	}

	private class Target(
		val patch: RectF,
		val bounds: BubbleBounds,
		val scale: Float,
		val bubble: DetectedBubble?,
	) {
		constructor(patch: RectF, bubble: DetectedBubble, scale: Float) : this(
			patch,
			bubble.bounds,
			scale,
			bubble,
		)

		fun fit(
			room: RectF,
			bounds: BubbleBounds = this.bounds,
			joined: Boolean = bubble?.joined == true,
		) = bubbleZoomFactor(
			bounds.width / scale, bounds.height / scale,
			room.width(), room.height(), joined,
		)
	}

	private fun enlarge(
		pages: List<Page>,
		target: Target,
		page: Page,
		center: PointF?,
		room: RectF,
		zoomLevel: Int,
		force: Boolean = false,
	): Boolean {
		val density = root.resources.displayMetrics.density
		// If the page is already zoomed in too far to enlarge both, keep the held one usable.
		// Quadrant fallback steps still open a full-room crop even when the page is already zoomed.
		var bubble = target.bubble
		var bounds = target.bounds
		var zoom = target.fit(room)
		if (zoom < 1.1f && !force) {
			val single = bubble?.single
			if (single != null) {
				bubble = single
				bounds = single.bounds
				zoom = target.fit(room, bounds, single.joined)
			} else if (bubble != null && zoomLevel != BUBBLE_ZOOM_LEVEL_FULL_WIDTH) {
				zoom = target.fit(room, bounds, bubble.joined)
				if (zoom < 1.1f) return false
			} else if (bubble == null && zoomLevel != BUBBLE_ZOOM_LEVEL_FULL_WIDTH) {
				return false
			}
			if (zoom < 1.1f && zoomLevel != BUBBLE_ZOOM_LEVEL_FULL_WIDTH) return false
		}
		val box = bounds
		val crop = RectF(
			target.patch.left + box.left / target.scale, target.patch.top + box.top / target.scale,
			target.patch.left + box.right / target.scale, target.patch.top + box.bottom / target.scale,
		)
		if (!crop.intersect(target.patch)) return false
		if (crop.width() <= 0f || crop.height() <= 0f || room.width() <= 0f || room.height() <= 0f) return false
		if (bubble != null) lastBubble = page.identity to RectF(crop)
		zoom = adjustBubbleZoom(
			zoom, zoomLevel, crop.width(), crop.height(), room.width(), room.height(), bubble?.joined == true,
		)
		val location = IntArray(2)
		root.getLocationOnScreen(location)
		val cx = crop.centerX() - location[0]
		val cy = crop.centerY() - location[1]
		val w = crop.width() * zoom
		val h = crop.height() * zoom
		val x = (cx - w / 2).coerceIn(room.left, maxOf(room.left, room.right - w)).roundToInt()
		val y = (cy - h / 2).coerceIn(room.top, maxOf(room.top, room.bottom - h)).roundToInt()
		val path = bubble?.let { it.toPath(zoom / target.scale) }
		// Clamping near an edge can leave part of the original visible. Blank only
		// that bubble with its own paper colour, underneath the moving close-up.
		val cover = if (bubble != null && path != null) {
			val paper = Paint(Paint.ANTI_ALIAS_FLAG).apply {
				color = bubble.paperColor
				colorFilter = page.image.colorFilter
				style = Paint.Style.FILL_AND_STROKE
				strokeJoin = Paint.Join.ROUND
				strokeWidth = 3 * density * zoom
			}
			object : View(root.context) {
				override fun onDraw(canvas: Canvas) {
					canvas.translate(crop.left - location[0], crop.top - location[1])
					canvas.scale(1f / zoom, 1f / zoom)
					canvas.drawPath(path, paper)
				}
			}.also {
				it.layout(0, 0, root.width, root.height)
				root.overlay.add(it)
			}
		} else {
			null
		}
		dismiss()
		val view = object : View(root.context) {
			override fun onDraw(canvas: Canvas) {
				if (path != null) canvas.clipPath(path)
				pages.draw(canvas, crop, zoom)
			}
		}
		view.layout(x, y, x + ceil(w).toInt(), y + ceil(h).toInt())
		root.overlay.add(view)
		val motion = ValueAnimator.ofFloat(0f, 1f)
		val positionCheck = ViewTreeObserver.OnPreDrawListener {
			// If the page moves, there is no longer a valid position to return to.
			if (!page.image.isShown || page.image.getCenter() != center || page.image.visiblePage() != page) {
				if (motion === animation) dismiss(animate = false) else motion.end()
			}
			true
		}
		root.viewTreeObserver.addOnPreDrawListener(positionCheck)
		isEnabled = true
		animation = motion
		motion.duration = 150
		motion.addUpdateListener {
			val remaining = 1f - it.animatedFraction
			view.scaleX = 1f - remaining * (1f - 1f / zoom)
			view.scaleY = view.scaleX
			view.translationX = (cx - x - w / 2) * remaining
			view.translationY = (cy - y - h / 2) * remaining
		}
		motion.doOnEnd {
			if (motion !== animation) {
				root.viewTreeObserver.removeOnPreDrawListener(positionCheck)
				root.overlay.remove(view)
				cover?.let(root.overlay::remove)
			}
		}
		motion.start()
		return true
	}

	// Smooth the steps of the pixel boundary with short curves in display coordinates.
	private fun DetectedBubble.toPath(scale: Float) = Path().apply {
		val stride = 4
		// Average five neighbouring samples around the closed contour. Keep
		// sharp corners and tail tips if averaging would move them a pixel.
		fun smooth(i: Int, origin: Int): Float {
			val center = points[i]
			val n = points.size
			val delta = points[(i + n - 8) % n] + points[(i + n - 4) % n] +
				points[(i + 4) % n] + points[(i + 8) % n] - 4 * center
			val shift = if (delta in -4..4) delta / 5f else 0f
			return (center - origin + shift) * scale
		}
		val last = (points.size - 2) / stride * stride
		var x = smooth(0, bounds.left)
		var y = smooth(1, bounds.top)
		moveTo((smooth(last, bounds.left) + x) / 2, (smooth(last + 1, bounds.top) + y) / 2)
		for (i in 0..last step stride) {
			val next = if (i == last) 0 else i + stride
			val nx = smooth(next, bounds.left)
			val ny = smooth(next + 1, bounds.top)
			quadTo(x, y, (x + nx) / 2, (y + ny) / 2)
			x = nx
			y = ny
		}
		close()
	}

	private data class Page(
		val image: SubsamplingScaleImageView, val bounds: RectF, val fullBounds: RectF,
		val left: Int, val top: Int, val scale: Float,
		val imageScale: Float = image.scale,
		val identity: PageIdentity?,
	)

	private fun View.readerPageIdentity(): PageIdentity? {
		val tag = getTag(R.id.tag_reader_page_identity) as? Triple<*, *, *> ?: return null
		val chapterId = tag.first as? Long ?: return null
		val pageId = tag.second as? Long ?: return null
		val isSecondHalf = tag.third as? Boolean ?: return null
		return Triple(chapterId, pageId, isSecondHalf)
	}

	private fun SubsamplingScaleImageView.visiblePage(includeOffscreen: Boolean = false): Page? {
		val visible = Rect()
		val hasVisibleBounds = getGlobalVisibleRect(visible)
		if (!hasVisibleBounds && !includeOffscreen) return null
		val location = IntArray(2)
		if (hasVisibleBounds) {
			rootView.getLocationOnScreen(location)
			visible.offset(location[0], location[1])
		}
		getLocationOnScreen(location)
		var factor = 1f
		for (parent in ancestors) if (parent is View) factor *= parent.scaleX
		val rotated = orientation == SubsamplingScaleImageView.ORIENTATION_90 ||
			orientation == SubsamplingScaleImageView.ORIENTATION_270
		val shownWidth = (if (rotated) sHeight else sWidth).toFloat()
		val shownHeight = (if (rotated) sWidth else sHeight).toFloat()
		val corners = listOf(
			sourceToViewCoord(0f, 0f),
			sourceToViewCoord(shownWidth, 0f),
			sourceToViewCoord(0f, shownHeight),
			sourceToViewCoord(shownWidth, shownHeight),
		).mapNotNull { it }
		if (corners.size != 4) return null
		val fullBounds = RectF(
			location[0] + corners.minOf { it.x } * factor,
			location[1] + corners.minOf { it.y } * factor,
			location[0] + corners.maxOf { it.x } * factor,
			location[1] + corners.maxOf { it.y } * factor,
		)
		val bounds = RectF(fullBounds)
		if (!includeOffscreen && !bounds.intersect(RectF(visible))) return null
		return Page(this, bounds, fullBounds, location[0], location[1], factor, identity = readerPageIdentity())
	}

	private fun List<Page>.draw(canvas: Canvas, crop: RectF, zoom: Float, unfiltered: Boolean = false) {
		canvas.scale(zoom, zoom)
		canvas.translate(-crop.left, -crop.top)
		for (page in this) {
			if (!RectF.intersects(crop, page.bounds)) continue
			canvas.withSave {
				clipRect(page.bounds)
				translate(page.left.toFloat(), page.top.toFloat())
				scale(page.scale, page.scale)
				// Sample the original ink even when the reader dims or inverts the page.
				val filter = page.image.colorFilter
				if (unfiltered && filter != null) {
					page.image.colorFilter = null
					try {
						page.image.draw(this)
					} finally {
						page.image.colorFilter = filter
					}
				} else {
					page.image.draw(this)
				}
			}
		}
	}
}
