// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.metallic.chiaki.R

/**
 * A console in the Console home look: its name beside its power light. The chosen one has a light
 * edge. With a glyph instead of a name it is one of the buttons after the consoles.
 */
class ConsoleChipView(context: Context): AppCompatTextView(context)
{
	private val density = resources.displayMetrics.density
	val size = (58 * density).toInt()

	private val regular = ResourcesCompat.getFont(context, R.font.mukta)
	private val semibold = ResourcesCompat.getFont(context, R.font.mukta_semibold)

	var glyph: Drawable? = null
		set(value) { field = value?.mutate(); invalidate() }

	var light: ConsoleLight? = null
		set(value) { if(field != value) { field = value; invalidate() } }

	var chosen = false
		set(value)
		{
			if(field == value)
				return
			field = value
			isSelected = value
			typeface = if(value) semibold else regular
			invalidate()
		}

	private val card = ContextCompat.getColor(context, R.color.ch_card)
	private val cardFocused = ContextCompat.getColor(context, R.color.ch_card_focused)
	private val lumen = ContextCompat.getColor(context, R.color.ch_lumen)
	private val standby = ContextCompat.getColor(context, R.color.ch_standby)
	private val mist = ContextCompat.getColor(context, R.color.ch_mist)
	private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
	private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
	private val rect = RectF()

	init
	{
		isFocusable = true
		isClickable = true
		// It draws its own focus
		if(android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
			defaultFocusHighlightEnabled = false
		typeface = regular
		setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
		setTextColor(lumen)
		gravity = Gravity.CENTER_VERTICAL
		maxLines = 1
		ellipsize = TextUtils.TruncateAt.END
		includeFontPadding = false
		minHeight = size
		minWidth = size
		// Room for as many letters with large text
		maxWidth = (190 / 15.5f * textSize).toInt()
		setPadding((26 * density).toInt(), 0, (14 * density).toInt(), 0)
	}

	override fun onDraw(canvas: Canvas)
	{
		val w = width.toFloat()
		val h = height.toFloat()
		val radius = 16 * density
		rect.set(0f, 0f, w, h)
		fill.color = if(isFocused || isPressed) cardFocused else card
		canvas.drawRoundRect(rect, radius, radius, fill)

		light?.let {
			val left = 13 * density
			val barWidth = 4 * density
			val barHeight = 26 * density
			rect.set(left, (h - barHeight) / 2, left + barWidth, (h + barHeight) / 2)
			if(it == ConsoleLight.OFF)
			{
				line.strokeWidth = density
				line.color = mist
				canvas.drawRoundRect(rect, barWidth / 2, barWidth / 2, line)
			}
			else
			{
				fill.color = if(it == ConsoleLight.STANDBY) standby else lumen
				canvas.drawRoundRect(rect, barWidth / 2, barWidth / 2, fill)
			}
		}

		glyph?.let {
			val g = (24 * density).toInt()
			val left = (width - g) / 2
			val top = (height - g) / 2
			it.setBounds(left, top, left + g, top + g)
			it.draw(canvas)
		}

		if(chosen || isFocused)
		{
			line.strokeWidth = 2.5f * density
			line.color = lumen
			val inset = line.strokeWidth / 2
			rect.set(inset, inset, w - inset, h - inset)
			canvas.drawRoundRect(rect, radius - inset, radius - inset, line)
		}
		super.onDraw(canvas)
	}

	override fun drawableStateChanged()
	{
		super.drawableStateChanged()
		invalidate()
	}
}
