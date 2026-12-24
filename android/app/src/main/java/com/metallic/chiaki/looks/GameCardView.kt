// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.metallic.chiaki.R
import kotlin.math.max

/**
 * A square in the row of games: the cover of a game, or the console itself with its last picture. A game without a
 * cover shows its name instead. Chosen, it gets a ring; with a controller on it, the ring is thicker.
 */
class GameCardView(context: Context): View(context)
{
	private val density = resources.displayMetrics.density
	private val lumen = ContextCompat.getColor(context, R.color.ch_lumen)
	private val standby = ContextCompat.getColor(context, R.color.ch_standby)
	private val card = ContextCompat.getColor(context, R.color.ch_card)
	private val picturePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
	private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
	private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = lumen }
	private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
		color = lumen
		typeface = ResourcesCompat.getFont(context, R.font.mukta_semibold)
	}
	private val rect = RectF()
	private val shape = Path()

	/** The space around the card, for the ring */
	private val margin = 5 * density

	var chosen = false
		set(value) { field = value; invalidate() }

	private var name = ""
	private var picture: Bitmap? = null
	/** The state of the console, or null for a game */
	private var light: ConsoleLight? = null
	private var label: StaticLayout? = null

	init
	{
		isFocusable = true
		isClickable = true
		if(android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
			defaultFocusHighlightEnabled = false
	}

	fun showGame(name: String, cover: Bitmap?)
	{
		light = null
		show(name, cover)
	}

	fun showConsole(name: String, light: ConsoleLight, lastPicture: Bitmap?)
	{
		this.light = light
		show(name, lastPicture)
	}

	private fun show(name: String, picture: Bitmap?)
	{
		this.name = name
		this.picture = picture
		updateLabel()
		invalidate()
	}

	private fun updateLabel()
	{
		val room = (width - 2 * margin - 16 * density).toInt()
		// Large text, but not so large that a name breaks into pieces. The chosen name is written out above the row.
		textPaint.textSize = minOf(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, resources.displayMetrics), room * 0.22f)
		label = if(room <= 0 || light == null && picture != null) null
			else StaticLayout.Builder.obtain(name, 0, name.length, textPaint, room)
				.setLineSpacing(0f, 0.85f)
				.setIncludePad(false)
				.setMaxLines(3)
				.setEllipsize(android.text.TextUtils.TruncateAt.END)
				.setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
				.build()
	}

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int)
	{
		super.onSizeChanged(w, h, oldw, oldh)
		rect.set(margin, margin, w - margin, h - margin)
		shape.reset()
		shape.addRoundRect(rect, 12 * density, 12 * density, Path.Direction.CW)
		updateLabel()
	}

	override fun onDraw(canvas: Canvas)
	{
		val saved = canvas.save()
		canvas.clipPath(shape)
		canvas.drawColor(card)
		picture?.let {
			val scale = max(rect.width() / it.width, rect.height() / it.height)
			val left = rect.centerX() - it.width * scale / 2
			val top = rect.centerY() - it.height * scale / 2
			// The console's own card is about its name, the picture is only a reminder
			picturePaint.alpha = if(light != null) 110 else 255
			canvas.drawBitmap(it, null, RectF(left, top, left + it.width * scale, top + it.height * scale), picturePaint)
		}
		if(isPressed)
			canvas.drawColor(0x33FFFFFF)
		canvas.restoreToCount(saved)
		label?.let {
			canvas.save()
			canvas.translate(margin + 8 * density, height - margin - 8 * density - it.height)
			it.draw(canvas)
			canvas.restore()
		}
		light?.let {
			fill.color = if(it == ConsoleLight.STANDBY) standby else lumen
			fill.alpha = if(it == ConsoleLight.OFF) 90 else 255
			canvas.drawRoundRect(margin + 9 * density, margin + 10 * density, margin + 33 * density, margin + 14 * density, 2 * density, 2 * density, fill)
		}
		if(chosen || isFocused)
		{
			ring.strokeWidth = (if(isFocused) 3.5f else 2f) * density
			val out = ring.strokeWidth / 2 + 1.5f * density
			rect.inset(-out, -out)
			canvas.drawRoundRect(rect, 14 * density, 14 * density, ring)
			rect.inset(out, out)
		}
	}

	override fun drawableStateChanged()
	{
		super.drawableStateChanged()
		invalidate()
	}

	override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo)
	{
		super.onInitializeAccessibilityNodeInfo(info)
		info.className = android.widget.Button::class.java.name
		info.isSelected = chosen
	}
}
