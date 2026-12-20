package org.koitharu.kotatsu.reader.ui.pager.standard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import androidx.viewpager2.widget.ViewPager2
import kotlin.math.abs
import kotlin.math.sin

class SimulationPageTransformer(private val isRtl: Boolean = false) : ViewPager2.PageTransformer {

	override fun transformPage(page: View, position: Float) {
		val turnPosition = if (isRtl) -position else position
		val progress = abs(turnPosition).coerceIn(0f, 1f)
		page.translationX = -position * page.width
		page.pivotX = if (turnPosition < 0f) page.width.toFloat() else 0f
		page.pivotY = page.height / 2f
		page.cameraDistance = page.resources.displayMetrics.density * CAMERA_DISTANCE_DP
		page.rotationY = when {
			turnPosition < 0f -> 90f * progress
			turnPosition > 0f -> -90f * progress
			else -> 0f
		}
		page.scaleY = 1f - sin(progress * Math.PI).toFloat() * PAGE_BEND_SCALE
		page.translationZ = if (turnPosition < 0f) 1f else 0f
		(page.foreground as? CurlShadowDrawable ?: CurlShadowDrawable().also {
			page.foreground = it
		}).setFold(progress, turnPosition > 0f, page.width, page.height)
	}

	private class CurlShadowDrawable : Drawable() {

		private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
		private var progress = 0f
		private var foldFromLeft = false

		fun setFold(progress: Float, fromLeft: Boolean, width: Int, height: Int) {
			this.progress = progress
			foldFromLeft = fromLeft
			setBounds(0, 0, width, height)
			invalidateSelf()
		}

		override fun draw(canvas: Canvas) {
			val intensity = sin(progress * Math.PI).toFloat()
			if (intensity <= 0f || bounds.isEmpty) return

			val width = bounds.width().toFloat()
			val foldX = if (foldFromLeft) width * progress else width * (1f - progress)
			val extent = width * FOLD_SHADOW_WIDTH * intensity
			val left = (foldX - extent).coerceAtLeast(0f)
			val right = (foldX + extent).coerceAtMost(width)
			if (right <= left) return

			paint.shader = LinearGradient(
				left,
				0f,
				right,
				0f,
				intArrayOf(Color.TRANSPARENT, Color.argb((intensity * MAX_SHADOW_ALPHA).toInt(), 0, 0, 0), Color.TRANSPARENT),
				floatArrayOf(0f, 0.5f, 1f),
				Shader.TileMode.CLAMP,
			)
			canvas.drawRect(left, 0f, right, bounds.height().toFloat(), paint)
			paint.shader = null
		}

		override fun setAlpha(alpha: Int) = Unit

		override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
			paint.colorFilter = colorFilter
		}

		@Deprecated("Deprecated in Java")
		override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
	}

	companion object {
		internal fun clearCurlShadow(page: View) {
			if (page.foreground is CurlShadowDrawable) page.foreground = null
		}

		private const val CAMERA_DISTANCE_DP = 12_000f
		private const val FOLD_SHADOW_WIDTH = 0.14f
		private const val MAX_SHADOW_ALPHA = 92
		private const val PAGE_BEND_SCALE = 0.018f
	}
}
