// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.OvershootInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.metallic.chiaki.R

/**
 * The top edge of a console with its power light, and in it a game cartridge that has the last
 * picture of the stream as its label. The edge spans the view, the cartridge is as wide as
 * cartridgeWidth. The cartridge is seated while the console is on and stands out of the
 * console, showing its contacts, while it rests. Without a picture there is only the edge.
 */
class CartridgeView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null): View(context, attrs)
{
	private val density = resources.displayMetrics.density
	private val animate = context.animationsEnabled()

	private fun paint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = ContextCompat.getColor(context, color) }
	private val edgePaint = paint(R.color.ch_cartridge_edge)
	private val bodyPaint = paint(R.color.ch_cartridge)
	private val boardPaint = paint(R.color.ch_midnight)
	private val contactPaint = paint(R.color.ch_cartridge_contact)
	private val linePaint = paint(R.color.ch_cartridge_edge).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f }
	private val surface = ContextCompat.getColor(context, R.color.ch_card)
	private val surfacePaint = Paint()
	private val horizonPaint = Paint()
	private val picturePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
	private val lightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val lumen = ContextCompat.getColor(context, R.color.ch_lumen)
	private val standby = ContextCompat.getColor(context, R.color.ch_standby)
	private val mist = ContextCompat.getColor(context, R.color.ch_mist)
	private val matrix = Matrix()
	private val label = RectF(SIDE, TOP, WIDTH - SIDE, TOP + LABEL_HEIGHT)

	private var picture: Bitmap? = null
	private var light = ConsoleLight.OFF

	/** 0 in the console, 1 standing out of it, more while it is put in */
	private var lift = 1f
	private var animator: ValueAnimator? = null

	init
	{
		importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
	}

	fun show(picture: Bitmap?, light: ConsoleLight)
	{
		if(picture === this.picture && light == this.light)
			return
		val changed = picture !== this.picture
		if((picture == null) != (this.picture == null))
			requestLayout()
		this.picture = picture
		this.light = light
		if(changed && picture != null)
		{
			// Fills the label, cutting off what does not fit
			val scale = maxOf(label.width() / picture.width, label.height() / picture.height)
			matrix.setScale(scale, scale)
			matrix.postTranslate(label.centerX() - picture.width * scale / 2, label.centerY() - picture.height * scale / 2)
			picturePaint.shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
		}
		val target = if(light == ConsoleLight.ON) 0f else 1f
		animator?.cancel()
		if(!animate || picture == null)
			lift = target
		else
			animator = ValueAnimator.ofFloat(if(changed) INSERT_FROM else lift, target).apply {
				duration = 420
				interpolator = OvershootInterpolator(0.8f)
				addUpdateListener { lift = it.animatedValue as Float; invalidate() }
				start()
			}
		invalidate()
	}

	/** Of the cartridge and what is left of it, in pixels */
	var cartridgeWidth = 1
		set(value) { if(field != value) { field = value; requestLayout() } }
	var cartridgeStart = 0
		set(value) { if(field != value) { field = value; invalidate() } }

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
		setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), heightFor(cartridgeWidth, picture != null))

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int)
	{
		super.onSizeChanged(w, h, oldw, oldh)
		val edge = h - EDGE_HEIGHT * cartridgeWidth / WIDTH
		val down = LinearGradient(0f, edge, 0f, h.toFloat(), surface, ColorUtils.setAlphaComponent(surface, 0), Shader.TileMode.CLAMP)
		// Fades out beside the cartridge instead of ending there
		fun along(color: Int) = ColorUtils.setAlphaComponent(color, 0).let { none ->
			LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(none, color, color, none), floatArrayOf(0f, 0.08f, 0.7f, 1f), Shader.TileMode.CLAMP)
		}
		surfacePaint.shader = ComposeShader(down, along(Color.WHITE), PorterDuff.Mode.DST_IN)
		horizonPaint.shader = along(edgePaint.color)
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)
		val u = cartridgeWidth / WIDTH
		val edge = height - EDGE_HEIGHT * u
		if(picture != null)
		{
			canvas.save()
			// What is in the console is not seen
			canvas.clipRect(0f, -height.toFloat(), width.toFloat(), edge)
			canvas.translate(cartridgeStart.toFloat(), edge)
			canvas.scale(u, u)
			canvas.translate(0f, -BODY_HEIGHT - lift * LIFT)
			drawCartridge(canvas)
			canvas.restore()
		}
		canvas.drawRect(0f, edge, width.toFloat(), height.toFloat(), surfacePaint)
		canvas.drawRect(0f, edge, width.toFloat(), edge + density, horizonPaint)
		canvas.save()
		canvas.translate(cartridgeStart.toFloat(), edge)
		canvas.scale(u, u)
		drawLight(canvas, 11f)
		canvas.restore()
	}

	private fun drawCartridge(canvas: Canvas)
	{
		// The tongue that goes into the console, with the contacts at its end
		canvas.drawRect(TONGUE, BODY_HEIGHT - CORNER, WIDTH - TONGUE, BODY_HEIGHT + 2 * LIFT, boardPaint)
		val step = (WIDTH - 2 * TONGUE - 12) / CONTACTS
		for(i in 0 until CONTACTS)
		{
			val left = TONGUE + 6 + step * (i + 0.2f)
			canvas.drawRect(left, BODY_HEIGHT + 4, left + step * 0.6f, BODY_HEIGHT + 2 * LIFT, contactPaint)
		}
		canvas.drawPath(outline, bodyPaint)
		canvas.drawPath(outline, linePaint)
		// Grooves to hold it by, left and right of the middle
		for(i in 0..3)
		{
			val y = 9f + i * 5.5f
			canvas.drawRoundRect(SIDE + 4, y, WIDTH / 2 - 34, y + 2, 1f, 1f, edgePaint)
			canvas.drawRoundRect(WIDTH / 2 + 34, y, WIDTH - SIDE - 4, y + 2, 1f, 1f, edgePaint)
		}
		canvas.drawRoundRect(label, 7f, 7f, picturePaint)
	}

	private fun drawLight(canvas: Canvas, y: Float)
	{
		val color = when(light)
		{
			ConsoleLight.ON -> lumen
			ConsoleLight.STANDBY -> standby
			ConsoleLight.OFF -> mist
		}
		val left = WIDTH / 2 - 34
		val right = WIDTH / 2 + 34
		if(light != ConsoleLight.OFF)
			for(spread in 5 downTo 1)
			{
				lightPaint.color = ColorUtils.setAlphaComponent(color, 20)
				canvas.drawRoundRect(left - spread, y - 1.5f - spread, right + spread, y + 1.5f + spread, 1.5f + spread, 1.5f + spread, lightPaint)
			}
		lightPaint.color = if(light == ConsoleLight.OFF) ColorUtils.setAlphaComponent(color, 90) else color
		canvas.drawRoundRect(left, y - 1.5f, right, y + 1.5f, 1.5f, 1.5f, lightPaint)
	}

	companion object
	{
		/** The cartridge's sizes are for this width and scale with it */
		private const val WIDTH = 300f
		private const val CORNER = 16f
		private const val TOP = 36f
		private const val SIDE = 12f
		private const val LABEL_HEIGHT = (WIDTH - 2 * SIDE) * 9 / 16
		private const val SHOULDER = 20f
		private const val TONGUE = 30f
		private const val BODY_HEIGHT = TOP + LABEL_HEIGHT + SIDE + SHOULDER
		/** How far it stands out while the console rests */
		private const val LIFT = 16f
		private const val EDGE_HEIGHT = 30f
		private const val CONTACTS = 18
		private const val INSERT_FROM = 2.4f
		private const val HEIGHT = LIFT + BODY_HEIGHT + EDGE_HEIGHT

		/** Rounded, with a notch at both lower corners */
		private val outline = Path().apply {
			val right = WIDTH
			val shoulder = BODY_HEIGHT - SHOULDER
			moveTo(CORNER, 0f)
			lineTo(right - CORNER, 0f)
			quadTo(right, 0f, right, CORNER)
			lineTo(right, shoulder - 6)
			quadTo(right, shoulder, right - 6, shoulder)
			lineTo(right - TONGUE / 2, shoulder)
			lineTo(right - TONGUE / 2, BODY_HEIGHT)
			lineTo(TONGUE / 2, BODY_HEIGHT)
			lineTo(TONGUE / 2, shoulder)
			lineTo(6f, shoulder)
			quadTo(0f, shoulder, 0f, shoulder - 6)
			lineTo(0f, CORNER)
			quadTo(0f, 0f, CORNER, 0f)
			close()
		}

		fun heightFor(cartridgeWidth: Int, picture: Boolean = true) = (cartridgeWidth / WIDTH * if(picture) HEIGHT else EDGE_HEIGHT).toInt()

		/** The widest cartridge that is not higher */
		fun widthFor(height: Int) = (height / HEIGHT * WIDTH).toInt()
	}
}
