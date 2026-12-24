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
import androidx.core.graphics.Insets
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
	/** Null without trophies */
	var onTrophies: (() -> Unit)? = null
		set(value)
		{
			field = value
			binding.thirdRow.isVisible = value != null
		}
	/** Called when the top edge of the open sheet moves, with its place in the parent, or null when closed */
	var onTopChanged: (Int?) -> Unit = {}

	var transformMode = TransformMode.FIT
		private set
	private var open = false
	private var wide: Boolean? = null
	private var low: Boolean? = null
	private var evenActions: Boolean? = null
	private var graphFits: Boolean? = null
	private var edges = Insets.NONE
	private var delays: List<Float> = emptyList()

	init
	{
		binding.touchButtonsTile.setIcon(R.drawable.ic_menu_controller)
		binding.touchpadTile.setIcon(R.drawable.ic_menu_touchpad)
		binding.microphoneTile.setIcon(R.drawable.ic_menu_microphone)
		binding.pictureTile.setIcon(R.drawable.ic_menu_fill)
		binding.trophiesTile.setIcon(R.drawable.ic_trophy)
		binding.trophiesTile.isDoor = true
		binding.trophiesTile.setOnClickListener { onTrophies?.invoke() }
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
			val low = v.height < dp(480)
			val evenActions = actionsFitEvenly()
			val graphFits = graphFitsBesideNumbers()
			if(wide != this.wide || low != this.low || evenActions != this.evenActions || graphFits != this.graphFits)
				v.post { arrange(wide, low, evenActions, graphFits) }
		}
		binding.sheetScrollView.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> if(open) onTopChanged(v.top) }
		ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
			val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemBars())
			edges = cutout
			padSheet()
			insets
		}
		arrange(wide = false, low = false, evenActions = true, graphFits = true)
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

	private fun padSheet() = binding.sheetLayout.setPadding(dp(20) + edges.left, dp(if(low == true) 12 else 20),
		dp(20) + edges.right, dp(if(low == true) 12 else 24) + edges.bottom)

	/** With large text the longer label does not fit in half the width */
	private fun actionsFitEvenly(): Boolean
	{
		val sheet = binding.sheetLayout
		val half = (sheet.width - sheet.paddingLeft - sheet.paddingRight - dp(8)) / 2
		return listOf(binding.arrangeButton, binding.leaveButton).all { it.paint.measureText(it.text.toString()) + 2 * dp(12) < half }
	}

	/** On low screens the numbers stay on one line: with large text that takes the room of the graph */
	private fun graphFitsBesideNumbers(): Boolean
	{
		val sheet = binding.sheetLayout
		val actions = listOf(binding.arrangeButton, binding.leaveButton).sumOf { it.paint.measureText(it.text.toString()).toInt() + 2 * dp(16) } + dp(8 + 20)
		val room = sheet.width - sheet.paddingLeft - sheet.paddingRight - actions - dp(16)
		val numbers = context.getString(R.string.stream_quality_numbers, 60, 100, context.getString(R.string.stream_quality_nothing_lost))
		return binding.numbersTextView.paint.measureText(numbers) < room * 1.4f / 2.4f
	}

	/** wide: status and actions in one row above four tiles. low: the graph beside the numbers and lower tiles, to cover less of the picture. evenActions: both buttons equally wide on narrow screens. */
	private fun arrange(wide: Boolean, low: Boolean, evenActions: Boolean, graphFits: Boolean)
	{
		this.wide = wide
		this.low = low
		this.evenActions = evenActions
		this.graphFits = graphFits
		val match = LinearLayout.LayoutParams.MATCH_PARENT
		val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
		val beside = wide && low
		padSheet()
		listOf(binding.touchButtonsTile, binding.touchpadTile, binding.microphoneTile, binding.pictureTile).forEach { it.compact = beside }
		// Alone in its row on narrow screens
		binding.trophiesTile.compact = beside || !wide
		binding.statusLayout.orientation = if(beside) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
		binding.numbersLayout.layoutParams = LinearLayout.LayoutParams(if(beside) 0 else match, wrap, if(beside) 1.4f else 0f)
		binding.numbersTextView.setLineSpacing(0f, if(beside) 0.85f else 1f)
		binding.delayLayout.layoutParams = LinearLayout.LayoutParams(if(beside) 0 else match, wrap, if(beside) 1f else 0f).apply {
			if(beside) marginStart = dp(16)
		}
		binding.delayLayout.isVisible = !beside || graphFits

		binding.tilesLayout.orientation = if(wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
		binding.tilesLayout.layoutParams = LinearLayout.LayoutParams(match, wrap).apply {
			topMargin = dp(if(beside) 8 else 16)
			if(!wide) bottomMargin = dp(14)
		}
		val rows = listOf(binding.firstRow, binding.secondRow, binding.thirdRow)
		rows.forEachIndexed { i, row ->
			row.layoutParams = LinearLayout.LayoutParams(if(wide) 0 else match, if(wide) match else wrap, if(!wide) 0f else row.childCount.toFloat()).apply {
				if(i > 0 && wide) marginStart = dp(8) else if(i > 0) topMargin = dp(8)
			}
		}

		val actions = binding.actionsLayout
		val parent = if(wide) binding.topLayout else binding.sheetLayout
		if(actions.parent !== parent)
		{
			(actions.parent as ViewGroup).removeView(actions)
			parent.addView(actions)
		}
		actions.layoutParams = LinearLayout.LayoutParams(if(wide) wrap else match, wrap).apply { if(wide) marginStart = dp(20) }
		listOf(binding.arrangeButton, binding.leaveButton).forEachIndexed { i, button ->
			button.layoutParams = LinearLayout.LayoutParams(if(wide || !evenActions) wrap else 0, wrap, if(wide) 0f else 1f).apply {
				if(i > 0) marginStart = dp(8)
			}
			val side = dp(if(beside) 16 else if(wide) 20 else 12)
			button.setPadding(side, button.paddingTop, side, button.paddingBottom)
		}
		showDelay()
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
		delays = quality.delays
		showDelay()
	}

	private fun showDelay()
	{
		binding.delayGraph.values = delays
		binding.delayTextView.text = when
		{
			delays.isEmpty() -> context.getString(R.string.stream_quality_delay)
			wide == true && low == true -> context.getString(R.string.stream_quality_highest, delays.max().roundToInt())
			else -> context.getString(R.string.stream_quality_delay_highest, delays.max().roundToInt())
		}
	}
}
