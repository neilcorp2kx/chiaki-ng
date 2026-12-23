// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.Gravity
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.metallic.chiaki.R

/** A switch of the Console home stream menu: a tile with an icon, light while it is on */
class MenuTileView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null): AppCompatCheckBox(context, attrs)
{
	private val density = resources.displayMetrics.density
	private val lumen = ContextCompat.getColor(context, R.color.ch_lumen)
	private val midnight = ContextCompat.getColor(context, R.color.ch_midnight)
	private val off = ContextCompat.getColor(context, R.color.ch_menu_tile)
	private val pressedOff = ContextCompat.getColor(context, R.color.ch_card_focused)
	private val glow = ContextCompat.getColor(context, R.color.ch_glow)
	private val regular = ResourcesCompat.getFont(context, R.font.mukta)
	private val semibold = ResourcesCompat.getFont(context, R.font.mukta_semibold)
	private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
	private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * density }
	private val rect = RectF()
	private var icon: Drawable? = null

	init
	{
		buttonDrawable = null
		background = null
		if(android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
			defaultFocusHighlightEnabled = false
		gravity = Gravity.BOTTOM or Gravity.START
		includeFontPadding = false
		textSize = 15.5f
		maxLines = 2
		setLineSpacing(0f, 0.85f)
		minHeight = (84 * density).toInt()
		setPadding((13 * density).toInt(), (40 * density).toInt(), (4 * density).toInt(), (10 * density).toInt())
		updateLook()
	}

	fun setIcon(@DrawableRes id: Int)
	{
		icon = ContextCompat.getDrawable(context, id)?.mutate()
		updateLook()
	}

	override fun setChecked(checked: Boolean)
	{
		super.setChecked(checked)
		// Also called by the constructor of the superclass, before this class is ready
		@Suppress("SENSELESS_COMPARISON")
		if(rect != null)
			updateLook()
	}

	override fun setEnabled(enabled: Boolean)
	{
		super.setEnabled(enabled)
		alpha = if(enabled) 1f else 0.55f
	}

	private fun updateLook()
	{
		val content = if(isChecked) midnight else lumen
		setTextColor(content)
		typeface = if(isChecked) semibold else regular
		icon?.setTint(content)
		invalidate()
	}

	override fun onDraw(canvas: Canvas)
	{
		val radius = 18 * density
		rect.set(0f, 0f, width.toFloat(), height.toFloat())
		fill.color = if(isChecked) lumen else if(isPressed) pressedOff else off
		canvas.drawRoundRect(rect, radius, radius, fill)
		if(isFocused)
		{
			// Light on a dark tile, blue on a light one
			ring.color = if(isChecked) glow else lumen
			val inset = ring.strokeWidth / 2
			rect.inset(inset, inset)
			canvas.drawRoundRect(rect, radius - inset, radius - inset, ring)
		}
		icon?.let {
			val left = (13 * density).toInt()
			val top = (11 * density).toInt()
			val size = (24 * density).toInt()
			it.setBounds(left, top, left + size, top + size)
			it.draw(canvas)
		}
		super.onDraw(canvas)
	}

	override fun drawableStateChanged()
	{
		super.drawableStateChanged()
		invalidate()
	}
}
