// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.metallic.chiaki.R
import kotlin.math.roundToInt

/**
 * The last picture of a stream behind the text of the Console home look. It fills the view down to
 * pictureBottom and darkens towards textTop, so the text can be read on any picture. While
 * connecting, clarity takes it from dark and blurred (0) to clear (1).
 */
class LastPictureView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null): View(context, attrs)
{
	private val density = resources.displayMetrics.density
	private val animate = context.animationsEnabled()
	private val midnight = ContextCompat.getColor(context, R.color.ch_midnight)

	/** The picture in three strengths of blur; the blurred ones are small and scaled up smoothly */
	private class Layers(val sharp: Bitmap, blurred: Boolean)
	{
		val soft = if(blurred) blur(sharp, 160, 2) else null
		val faint = if(blurred) blur(sharp, 48, 2) else null
	}

	private var current: Layers? = null
	private var previous: Layers? = null
	private var fade = 1f
	private var fadeAnimator: ValueAnimator? = null
	private var clarityAnimator: ValueAnimator? = null
	private var clarityTarget = 1f
	private var clarity = 1f

	/** Where the picture ends, in pixels; 0 for the whole view */
	var pictureBottom = 0
		set(value) { if(field != value) { field = value; updateShade(); invalidate() } }

	/** Where the text over the picture starts, in pixels */
	var textTop = 0
		set(value) { if(field != value) { field = value; updateShade(); invalidate() } }

	val hasPicture get() = current != null

	/** @param blurred also prepare the blurred versions, for a clarity below 1 */
	fun setPicture(bitmap: Bitmap?, blurred: Boolean = false)
	{
		if(current?.sharp === bitmap)
			return
		previous = current
		current = bitmap?.let { Layers(it, blurred) }
		fadeAnimator?.cancel()
		if(!animate || !isShown)
		{
			previous = null
			fade = 1f
			invalidate()
			return
		}
		fade = 0f
		fadeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
			duration = 350
			addUpdateListener {
				fade = it.animatedValue as Float
				if(fade >= 1f)
					previous = null
				invalidate()
			}
			start()
		}
	}

	fun setClarity(value: Float, smooth: Boolean = true)
	{
		if(value == clarityTarget)
			return
		clarityTarget = value
		clarityAnimator?.cancel()
		if(!animate || !smooth)
		{
			clarity = value
			invalidate()
			return
		}
		clarityAnimator = ValueAnimator.ofFloat(clarity, value).apply {
			duration = 900
			addUpdateListener { clarity = it.animatedValue as Float; invalidate() }
			start()
		}
	}

	private val picturePaint = Paint(Paint.FILTER_BITMAP_FLAG)
	private val shadePaint = Paint()
	private val topPaint = Paint()
	private val source = Rect()
	private val target = RectF()

	private val pictureEnd get() = if(pictureBottom in 1 until height) pictureBottom else height

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int)
	{
		super.onSizeChanged(w, h, oldw, oldh)
		updateShade()
	}

	private fun updateShade()
	{
		val end = pictureEnd.toFloat()
		if(end <= 0f)
			return
		val text = (textTop / end).coerceIn(0.02f, 0.98f)
		// The picture fades out completely where it ends above the bottom of the view
		val last = if(pictureEnd < height) 0xff else 0xf0
		shadePaint.shader = LinearGradient(0f, 0f, 0f, end,
			intArrayOf(ColorUtils.setAlphaComponent(midnight, 0), ColorUtils.setAlphaComponent(midnight, 0), ColorUtils.setAlphaComponent(midnight, 0xcc), ColorUtils.setAlphaComponent(midnight, last)),
			floatArrayOf(0f, text * 0.5f, text, 1f), Shader.TileMode.CLAMP)
		// For the status bar and the buttons at the top
		topPaint.shader = LinearGradient(0f, 0f, 0f, 110 * density,
			ColorUtils.setAlphaComponent(midnight, 0x80), ColorUtils.setAlphaComponent(midnight, 0), Shader.TileMode.CLAMP)
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)
		if(current == null && previous == null || width == 0 || height == 0)
			return
		target.set(0f, 0f, width.toFloat(), pictureEnd.toFloat())
		previous?.let { drawLayers(canvas, it, if(current == null) 1f - fade else 1f) }
		current?.let { drawLayers(canvas, it, fade) }
		if(clarity < 1f)
			canvas.drawColor(ColorUtils.setAlphaComponent(midnight, (0x99 * (1f - clarity)).roundToInt()))
		canvas.drawRect(target, shadePaint)
		canvas.drawRect(0f, 0f, target.right, 110 * density, topPaint)
	}

	private fun drawLayers(canvas: Canvas, layers: Layers, alpha: Float)
	{
		if(layers.faint != null && layers.soft != null && clarity < 1f)
		{
			if(clarity < 0.5f)
				drawCropped(canvas, layers.faint, alpha)
			drawCropped(canvas, layers.soft, alpha * (clarity * 2f).coerceAtMost(1f))
			drawCropped(canvas, layers.sharp, alpha * (clarity * 2f - 1f).coerceAtLeast(0f))
		}
		else
			drawCropped(canvas, layers.sharp, alpha)
	}

	/** Fills the target, cutting off what does not fit */
	private fun drawCropped(canvas: Canvas, bitmap: Bitmap, alpha: Float)
	{
		if(alpha <= 0f)
			return
		val scale = maxOf(target.width() / bitmap.width, target.height() / bitmap.height)
		val w = (target.width() / scale).roundToInt().coerceIn(1, bitmap.width)
		val h = (target.height() / scale).roundToInt().coerceIn(1, bitmap.height)
		val left = (bitmap.width - w) / 2
		val top = (bitmap.height - h) / 2
		source.set(left, top, left + w, top + h)
		picturePaint.alpha = (255 * alpha).roundToInt()
		canvas.drawBitmap(bitmap, source, target, picturePaint)
	}

	init
	{
		importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
	}

	companion object
	{
		private fun blur(bitmap: Bitmap, width: Int, radius: Int): Bitmap
		{
			val height = (width * bitmap.height / bitmap.width).coerceAtLeast(1)
			// Halve step by step, so that small bright details do not flicker in or out
			var small = bitmap
			while(small.width / 2 >= width)
				small = Bitmap.createScaledBitmap(small, small.width / 2, (small.height / 2).coerceAtLeast(1), true)
			small = Bitmap.createScaledBitmap(small, width, height, true)
			val pixels = IntArray(width * height)
			small.getPixels(pixels, 0, width, 0, 0, width, height)
			repeat(2) {
				boxBlur(pixels, width, height, radius, 1, width)
				boxBlur(pixels, height, width, radius, width, 1)
			}
			return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
		}

		/** Blurs along lines of the given length; step is the distance between pixels of a line, next between lines */
		private fun boxBlur(pixels: IntArray, length: Int, lines: Int, radius: Int, step: Int, next: Int)
		{
			val line = IntArray(length)
			for(l in 0 until lines)
			{
				for(i in 0 until length)
					line[i] = pixels[l * next + i * step]
				for(i in 0 until length)
				{
					var r = 0
					var g = 0
					var b = 0
					for(o in -radius..radius)
					{
						val p = line[(i + o).coerceIn(0, length - 1)]
						r += p shr 16 and 0xff
						g += p shr 8 and 0xff
						b += p and 0xff
					}
					val n = radius * 2 + 1
					pixels[l * next + i * step] = (0xff shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
				}
			}
		}
	}
}
