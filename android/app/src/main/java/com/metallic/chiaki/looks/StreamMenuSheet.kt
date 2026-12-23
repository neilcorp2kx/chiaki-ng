// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import com.metallic.chiaki.R
import com.metallic.chiaki.databinding.StreamMenuConsoleHomeBinding
import com.metallic.chiaki.stream.StreamQuality
import com.metallic.chiaki.stream.TransformMode
import kotlin.math.roundToInt

/**
 * The stream menu of the Console home look: a sheet from the bottom that says how the stream is
 * going, with every switch in view. Narrow screens stack its parts, wide ones put them side by
 * side so it covers less of the picture.
 */
class StreamMenuSheet(context: Context, parent: ViewGroup)
{
	val binding: StreamMenuConsoleHomeBinding = StreamMenuConsoleHomeBinding.inflate(LayoutInflater.from(context), parent, false)
	val root: View get() = binding.root
	private val context = context
	private val density = context.resources.displayMetrics.density
	private val animate = context.animationsEnabled()

	/** Tapped beside the sheet */
	var onClose: () -> Unit = {}
	var onTransformMode: (TransformMode) -> Unit = {}
	/** Called when the top edge of the open sheet moves, with its place in the parent, or null when closed */
	var onTopChanged: (Int?) -> Unit = {}

	var transformMode = TransformMode.FIT
		private set
	private var open = false
	private var wide: Boolean? = null

	init
	{
		binding.touchButtonsTile.setIcon(R.drawable.ic_menu_controller)
		binding.touchpadTile.setIcon(R.drawable.ic_menu_touchpad)
		binding.microphoneTile.setIcon(R.drawable.ic_menu_microphone)
		binding.pictureTile.setIcon(R.drawable.ic_menu_fill)
		root.isGone = true
		root.setOnClickListener { onClose() }
		binding.pictureTile.setOnClickListener {
			transformMode = when(transformMode)
			{
				TransformMode.FIT -> TransformMode.ZOOM
				TransformMode.ZOOM -> TransformMode.STRETCH
				TransformMode.STRETCH -> TransformMode.FIT
			}
			showTransformMode()
			onTransformMode(transformMode)
		}
		showTransformMode()
		root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
			val wide = v.width >= dp(640)
			if(wide != this.wide)
				v.post { arrange(wide) }
		}
		binding.sheetScrollView.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> if(open) onTopChanged(v.top) }
		ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
			val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemBars())
			binding.sheetLayout.setPadding(dp(20) + cutout.left, dp(20), dp(20) + cutout.right, dp(24) + cutout.bottom)
			insets
		}
		arrange(false)
	}

	private fun dp(value: Int) = (value * density).toInt()

	private fun showTransformMode()
	{
		// The same tap goes through all three, so the tile names the one that is on
		binding.pictureTile.setText(when(transformMode)
		{
			TransformMode.FIT -> R.string.stream_menu_picture_fit
			TransformMode.ZOOM -> R.string.stream_menu_picture_fill
			TransformMode.STRETCH -> R.string.stream_menu_picture_stretch
		})
		binding.pictureTile.isChecked = transformMode != TransformMode.FIT
	}

	private fun arrange(wide: Boolean)
	{
		this.wide = wide
		val match = LinearLayout.LayoutParams.MATCH_PARENT
		val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
		val across = if(wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
		binding.sheetLayout.orientation = across
		binding.sheetLayout.gravity = if(wide) Gravity.CENTER_VERTICAL else Gravity.TOP
		binding.tilesLayout.orientation = across
		binding.actionsLayout.orientation = if(wide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
		binding.statusLayout.layoutParams = if(wide) LinearLayout.LayoutParams(0, wrap, 1f) else LinearLayout.LayoutParams(match, wrap)
		binding.tilesLayout.layoutParams = if(wide)
			LinearLayout.LayoutParams(0, wrap, 2.3f).apply { marginStart = dp(16); marginEnd = dp(10) }
		else
			LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(16); bottomMargin = dp(14) }
		binding.actionsLayout.layoutParams = LinearLayout.LayoutParams(if(wide) dp(142) else match, wrap)
		for(tile in listOf(binding.touchButtonsTile, binding.touchpadTile, binding.microphoneTile, binding.pictureTile))
			tile.textSize = if(wide) 14.5f else 15.5f
		val rows = listOf(binding.firstRow, binding.secondRow)
		rows.forEachIndexed { i, row ->
			row.layoutParams = LinearLayout.LayoutParams(if(wide) 0 else match, if(wide) match else wrap, if(wide) 1f else 0f).apply {
				if(i > 0 && wide) marginStart = dp(8) else if(i > 0) topMargin = dp(8)
			}
		}
		val actions = listOf(binding.arrangeButton, binding.leaveButton)
		actions.forEachIndexed { i, button ->
			button.layoutParams = LinearLayout.LayoutParams(if(wide) match else 0, wrap, if(wide) 0f else 1f).apply {
				if(i > 0 && wide) topMargin = dp(8) else if(i > 0) marginStart = dp(8)
			}
		}
		binding.sheetScrollView.layoutParams = (binding.sheetScrollView.layoutParams as FrameLayout.LayoutParams).apply {
			width = match
			height = wrap
			gravity = Gravity.BOTTOM
		}
	}

	fun show()
	{
		if(open)
			return
		open = true
		val sheet = binding.sheetScrollView
		sheet.animate().cancel()
		val hidden = !root.isVisible
		root.isVisible = true
		ViewCompat.requestApplyInsets(root)
		if(hidden && animate)
		{
			// Its height is known after the first layout
			sheet.alpha = 0f
			sheet.post {
				if(!open)
					return@post
				sheet.translationY = sheet.height.toFloat()
				sheet.alpha = 1f
				sheet.animate().translationY(0f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
				onTopChanged(sheet.top)
			}
		}
		else
		{
			sheet.alpha = 1f
			sheet.translationY = 0f
			sheet.post { if(open) onTopChanged(sheet.top) }
		}
	}

	/** @return whether it was open */
	fun hide(): Boolean
	{
		if(!open)
			return false
		open = false
		onTopChanged(null)
		val sheet = binding.sheetScrollView
		sheet.animate().cancel()
		if(!animate)
		{
			root.isGone = true
			return true
		}
		sheet.animate().translationY(sheet.height.toFloat()).setDuration(180).withEndAction { if(!open) root.isGone = true }.start()
		return true
	}

	fun showQuality(quality: StreamQuality)
	{
		if(!open)
			return
		val verdict = quality.verdict
		binding.verdictTextView.setText(when(verdict)
		{
			StreamQuality.Verdict.MEASURING -> R.string.stream_quality_measuring
			StreamQuality.Verdict.SMOOTH -> R.string.stream_quality_smooth
			StreamQuality.Verdict.DELAYED -> R.string.stream_quality_delayed
			StreamQuality.Verdict.CHOPPY -> R.string.stream_quality_choppy
		})
		val latest = quality.latest
		binding.numbersTextView.text = if(latest == null) "" else
		{
			val lost = if(latest.packetLoss < 0.0005) context.getString(R.string.stream_quality_nothing_lost)
				else context.getString(R.string.stream_quality_lost, latest.packetLoss * 100.0)
			if(latest.delayMs > 0.0)
				context.getString(R.string.stream_quality_numbers, latest.fps.roundToInt(), latest.delayMs.roundToInt(), lost)
			else
				context.getString(R.string.stream_quality_numbers_no_delay, latest.fps.roundToInt(), lost)
		}
		val delays = quality.delays
		binding.delayGraph.values = delays
		binding.delayTextView.text = if(delays.isEmpty()) context.getString(R.string.stream_quality_delay) else
			context.getString(R.string.stream_quality_delay_highest, delays.max().roundToInt())
	}
}
