// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.metallic.chiaki.R
import com.metallic.chiaki.stream.StreamQuality
import kotlin.math.max

/** The network delay of the last minute as a line, the newest at the right */
class DelayGraphView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null): View(context, attrs)
{
	private val density = resources.displayMetrics.density
	private val path = Path()
	private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		style = Paint.Style.STROKE
		strokeWidth = 2 * density
		strokeJoin = Paint.Join.ROUND
		strokeCap = Paint.Cap.ROUND
		color = ContextCompat.getColor(context, R.color.ch_lumen)
	}

	var values: List<Float> = emptyList()
		set(value) { field = value; invalidate() }

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)
		if(values.size < 2)
			return
		// At least 50 ms high, so that small changes on a good connection stay small
		val top = max(50f, values.max())
		val inset = paint.strokeWidth
		val step = (width - 2 * inset) / (StreamQuality.SECONDS - 1)
		path.rewind()
		values.forEachIndexed { i, value ->
			val x = width - inset - (values.size - 1 - i) * step
			val y = height - inset - value / top * (height - 2 * inset)
			if(i == 0) path.moveTo(x, y) else path.lineTo(x, y)
		}
		canvas.drawPath(path, paint)
	}

	init
	{
		// The caption says it in words
		importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
	}
}
