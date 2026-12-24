package org.koitharu.kotatsu.reader.ui.pager.standard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import org.koitharu.kotatsu.reader.ui.pager.computeSinglePageCurlX
import kotlin.math.PI
import kotlin.math.sin

/**
 * Native View renderer for the Leaf-style cylindrical page curl. It only paints snapshots of the
 * pager pages; the live ReaderPageImageView views are never moved, scaled or re-laid out.
 */
class PageCurlOverlayView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
) : View(context, attrs) {

	private val frontPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
	private val backPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		isFilterBitmap = true
		colorFilter = PorterDuffColorFilter(Color.argb(96, 0, 0, 0), PorterDuff.Mode.SRC_ATOP)
	}
	private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
	private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val vertsFront = FloatArray(MESH_VERT_COUNT)
	private val vertsBack = FloatArray(MESH_VERT_COUNT)

	private var topBitmap: Bitmap? = null
	private var underBitmap: Bitmap? = null
	private var progress = 0f
	private var drawProgress = 0f
	private var peelingFromRight = true
	private var active = false

	init {
		setWillNotDraw(false)
		isClickable = false
		isFocusable = false
	}

	fun begin(
		top: Bitmap?,
		under: Bitmap?,
		isPeelingFromRight: Boolean,
		initialProgress: Float,
	) {
		recycleSnapshots()
		topBitmap = top
		underBitmap = under
		peelingFromRight = isPeelingFromRight
		progress = initialProgress.coerceIn(0f, 1f)
		drawProgress = progress
		active = true
		invalidate()
	}

	fun updateProgress(directionForward: Boolean, value: Float) {
		progress = value.coerceIn(0f, 1f)
		// Backward turns unroll the previous page from 1 toward 0, matching Leaf's geometry.
		drawProgress = if (directionForward) progress else 1f - progress
		invalidate()
	}

	fun clear() {
		active = false
		progress = 0f
		drawProgress = 0f
		recycleSnapshots()
		invalidate()
	}

	fun isActive(): Boolean = active

	private fun recycleSnapshots() {
		val recycled = HashSet<Bitmap>(2)
		topBitmap?.let { if (recycled.add(it)) it.recycle() }
		underBitmap?.let { if (recycled.add(it)) it.recycle() }
		topBitmap = null
		underBitmap = null
	}

	override fun onDetachedFromWindow() {
		super.onDetachedFromWindow()
		clear()
	}

	override fun onDraw(canvas: Canvas) {
		if (!active) return
		val top = topBitmap ?: return
		if (top.isRecycled) return
		val w = width.toFloat()
		val h = height.toFloat()
		if (w <= 0f || h <= 0f) return
		val t = drawProgress.coerceIn(0f, 1f)
		val apex = computeSinglePageCurlX(
			if (peelingFromRight) 1f else 0f,
			w,
			t,
			peelingFromRight,
			back = false,
		)

		val under = underBitmap
		if (under != null && !under.isRecycled) {
			val edge = apex.coerceIn(0f, w)
			canvas.save()
			if (peelingFromRight) {
				if (edge < w) canvas.clipRect(edge, 0f, w, h)
			} else if (edge > 0f) {
				canvas.clipRect(0f, 0f, edge, h)
			}
			canvas.drawBitmap(under, null, android.graphics.RectF(0f, 0f, w, h), bitmapPaint)
			canvas.restore()
		}

		drawCastShadow(canvas, apex, w, h, t)
		drawFace(canvas, top, t, back = false)
		// The back geometry projects columns in reverse order, which mirrors the sheet face.
		drawFace(canvas, top, t, back = true)
		drawSpecularRidge(canvas, apex, w, h, t)
	}

	private fun drawCastShadow(canvas: Canvas, apex: Float, w: Float, h: Float, t: Float) {
		val intensity = sin(t * PI).toFloat().coerceAtLeast(0f)
		val alpha = (0.20f * intensity * 255f).toInt().coerceIn(0, 255)
		if (alpha <= 2) return
		val shadowWidth = (w * 0.06f).coerceAtLeast(4f)
		val start = if (peelingFromRight) apex else (apex - shadowWidth).coerceAtLeast(0f)
		val end = if (peelingFromRight) (apex + shadowWidth).coerceAtMost(w) else apex
		if (end <= start) return
		shadowPaint.shader = if (peelingFromRight) {
			LinearGradient(
				start, 0f, end, 0f,
				intArrayOf(Color.argb(alpha, 0, 0, 0), Color.argb(alpha * 45 / 100, 0, 0, 0), Color.TRANSPARENT),
				floatArrayOf(0f, 0.4f, 1f),
				Shader.TileMode.CLAMP,
			)
		} else {
			LinearGradient(
				start, 0f, end, 0f,
				intArrayOf(Color.TRANSPARENT, Color.argb(alpha * 45 / 100, 0, 0, 0), Color.argb(alpha, 0, 0, 0)),
				floatArrayOf(0f, 0.6f, 1f),
				Shader.TileMode.CLAMP,
			)
		}
		canvas.drawRect(start, 0f, end, h, shadowPaint)
		shadowPaint.shader = null

		// A softer second shadow under the lifted sheet on the revealed page.
		val castWidth = (w * 0.10f).coerceAtLeast(6f)
		val castStart = if (peelingFromRight) apex else (apex - castWidth).coerceAtLeast(0f)
		val castEnd = if (peelingFromRight) (apex + castWidth).coerceAtMost(w) else apex
		if (castEnd > castStart) {
			val castAlpha = (alpha * 0.35f).toInt().coerceIn(0, 255)
			shadowPaint.shader = LinearGradient(
				castStart, 0f, castEnd, 0f,
				intArrayOf(Color.argb(castAlpha, 0, 0, 0), Color.TRANSPARENT),
				floatArrayOf(0f, 1f),
				Shader.TileMode.CLAMP,
			)
			canvas.drawRect(castStart, 0f, castEnd, h, shadowPaint)
			shadowPaint.shader = null
		}
	}

	private fun drawFace(canvas: Canvas, bitmap: Bitmap, t: Float, back: Boolean) {
		val w = width.toFloat()
		val h = height.toFloat()
		val vertices = if (back) vertsBack else vertsFront
		var i = 0
		for (row in 0..MESH_ROWS) {
			for (col in 0..MESH_COLS) {
				vertices[i++] = computeSinglePageCurlX(
					col.toFloat() / MESH_COLS,
					w,
					t,
					peelingFromRight,
					back,
				)
				vertices[i++] = row.toFloat() / MESH_ROWS * h
			}
		}
		canvas.drawBitmapMesh(
			bitmap,
			MESH_COLS,
			MESH_ROWS,
			vertices,
			0,
			null,
			0,
			if (back) backPaint else frontPaint,
		)
	}

	private fun drawSpecularRidge(canvas: Canvas, apex: Float, w: Float, h: Float, t: Float) {
		val intensity = sin(t * PI).toFloat().coerceAtLeast(0f)
		if (intensity <= 0.02f) return
		val ridgeWidth = (w * 0.035f).coerceAtLeast(3f)
		val center = apex.coerceIn(0f, w)
		val left = (center - ridgeWidth).coerceAtLeast(0f)
		val right = (center + ridgeWidth).coerceAtMost(w)
		if (right <= left) return
		val alpha = (0.34f * intensity * 255f).toInt().coerceIn(0, 255)
		highlightPaint.shader = LinearGradient(
			left, 0f, right, 0f,
			intArrayOf(Color.TRANSPARENT, Color.argb(alpha, 255, 255, 255), Color.TRANSPARENT),
			floatArrayOf(0f, 0.5f, 1f),
			Shader.TileMode.CLAMP,
		)
		canvas.drawRect(left, 0f, right, h, highlightPaint)
		highlightPaint.shader = null
	}

	private companion object {
		const val MESH_COLS = 36
		const val MESH_ROWS = 4
		const val MESH_VERT_COUNT = (MESH_COLS + 1) * (MESH_ROWS + 1) * 2
	}
}
