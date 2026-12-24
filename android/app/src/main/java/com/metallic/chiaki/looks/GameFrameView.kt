// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.metallic.chiaki.R
import com.metallic.chiaki.games.GameArtwork
import kotlin.math.max
import kotlin.math.min

/**
 * The store's wide art of the chosen game with its logo, in a frame. The art keeps its left side free for the
 * logo. Until it is loaded, or if the store has none, the square cover fills the frame.
 */
class GameFrameView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null): View(context, attrs)
{
	private val density = resources.displayMetrics.density
	private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
	private val shade = Paint()
	private val empty = ContextCompat.getColor(context, R.color.ch_card)
	private val target = RectF()
	private val shape = Path()

	private var cover: Bitmap? = null
	private var artwork: GameArtwork? = null
	private var loaded = false
	/** For a game without any picture */
	private val glyph = ContextCompat.getDrawable(context, R.drawable.ic_menu_controller)?.mutate()?.apply { setTint(ContextCompat.getColor(context, R.color.ch_mist)) }

	init
	{
		importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
	}

	fun showLoading()
	{
		loaded = false
		cover = null
		artwork = null
		invalidate()
	}

	/** Without artwork the cover, and without either a sign for a game */
	fun show(cover: Bitmap?, artwork: GameArtwork?)
	{
		loaded = true
		this.cover = cover
		this.artwork = artwork
		invalidate()
	}

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int)
	{
		super.onSizeChanged(w, h, oldw, oldh)
		shape.reset()
		shape.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), 16 * density, 16 * density, Path.Direction.CW)
		// Logos are usually white, and some art is too
		shade.shader = LinearGradient(0f, 0f, w * 0.6f, 0f, Color.argb(150, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP)
	}

	override fun onDraw(canvas: Canvas)
	{
		canvas.clipPath(shape)
		canvas.drawColor(empty)
		val art = artwork
		if(art == null)
		{
			if(cover == null && loaded)
			{
				val size = (56 * density).toInt()
				glyph?.setBounds((width - size) / 2, (height - size) / 2, (width + size) / 2, (height + size) / 2)
				glyph?.draw(canvas)
			}
			cover?.let { fill(canvas, it) }
			return
		}
		fill(canvas, art.background)
		// The figure is square with its content in the middle: right of the logo, like the store's finished pictures
		art.figure?.let { fit(canvas, it, width * 0.36f, 0f, width.toFloat(), height.toFloat(), 0.5f, 1f) }
		art.logo?.let {
			canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shade)
			val edge = width * 0.05f
			fit(canvas, it, edge, height * 0.3f, width * 0.43f, height - edge * 1.4f, 0f, 1f)
		}
	}

	/** Covers the whole frame, cut off at the longer side */
	private fun fill(canvas: Canvas, bitmap: Bitmap)
	{
		val scale = max(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
		val w = bitmap.width * scale
		val h = bitmap.height * scale
		target.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
		canvas.drawBitmap(bitmap, null, target, paint)
	}

	/** As large as fits in the area, at this place in what is left of it (0 is left or top, 1 right or bottom) */
	private fun fit(canvas: Canvas, bitmap: Bitmap, left: Float, top: Float, right: Float, bottom: Float, x: Float, y: Float)
	{
		val scale = min((right - left) / bitmap.width, (bottom - top) / bitmap.height)
		val w = bitmap.width * scale
		val h = bitmap.height * scale
		val l = left + (right - left - w) * x
		val t = top + (bottom - top - h) * y
		target.set(l, t, l + w, t + h)
		canvas.drawBitmap(bitmap, null, target, paint)
	}
}
