// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.metallic.chiaki.R
import com.metallic.chiaki.databinding.ItemTrophyBinding
import com.metallic.chiaki.databinding.TrophyPanelBinding
import com.metallic.chiaki.trophies.GameTrophies
import com.metallic.chiaki.trophies.RecentGame
import com.metallic.chiaki.trophies.Trophy
import java.text.NumberFormat

/** The trophies of the game, in a panel at the right of the stream, or at the bottom of a narrow screen */
class TrophyPanel(private val context: Context, parent: ViewGroup)
{
	private val binding = TrophyPanelBinding.inflate(LayoutInflater.from(context), parent, false)
	val root: View get() = binding.root
	private val density = context.resources.displayMetrics.density
	private val animate = context.animationsEnabled()
	private val adapter = Adapter()

	/** Tapped beside the panel */
	var onClose: () -> Unit = {}
	var onChooseGame: () -> Unit = {}
	var onGame: (RecentGame) -> Unit = {}
	var onBackToTrophies: () -> Unit = {}

	var isOpen = false
		private set
	private var atSide: Boolean? = null
	private var edges = Insets.NONE

	init
	{
		root.isGone = true
		root.setOnClickListener { onClose() }
		binding.listRecyclerView.layoutManager = LinearLayoutManager(context)
		binding.listRecyclerView.adapter = adapter
		binding.listRecyclerView.itemAnimator = null
		root.addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
			if(right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop)
				v.post { arrange() }
		}
		ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
			edges = insets.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemBars())
			pad()
			insets
		}
		head(context.getString(R.string.trophies_title))
	}

	private fun dp(value: Int) = (value * density).toInt()

	private fun arrange()
	{
		if(root.width == 0)
			return
		val side = root.width >= dp(600)
		atSide = side
		binding.panelLayout.setBackgroundResource(if(side) R.drawable.ch_panel_side else R.drawable.ch_menu_sheet)
		binding.panelLayout.updateLayoutParams<FrameLayout.LayoutParams> {
			// Large text gets more room, but the game stays in view
			width = if(side) minOf(dp(404) + edges.right + (dp(120) * (context.resources.configuration.fontScale - 1f).coerceIn(0f, 1f)).toInt(), root.width * 55 / 100)
				else FrameLayout.LayoutParams.MATCH_PARENT
			height = if(side) FrameLayout.LayoutParams.MATCH_PARENT else root.height * 62 / 100
			gravity = if(side) Gravity.END else Gravity.BOTTOM
		}
		pad()
	}

	private fun pad()
	{
		val side = atSide == true
		binding.panelLayout.setPadding(if(side) 0 else edges.left, dp(18) + if(side) edges.top else 0, edges.right, 0)
		binding.listRecyclerView.setPadding(dp(16), 0, dp(16), dp(12) + edges.bottom)
	}

	fun show()
	{
		if(isOpen)
			return
		isOpen = true
		root.isVisible = true
		ViewCompat.requestApplyInsets(root)
		val panel = binding.panelLayout
		panel.animate().cancel()
		panel.translationX = 0f
		panel.translationY = 0f
		panel.alpha = 1f
		if(!animate)
			return
		// Its place is known after the first layout
		panel.alpha = 0f
		panel.post {
			if(!isOpen)
				return@post
			if(atSide == true) panel.translationX = panel.width.toFloat() else panel.translationY = panel.height.toFloat()
			panel.alpha = 1f
			panel.animate().translationX(0f).translationY(0f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
		}
	}

	fun hide()
	{
		if(!isOpen)
			return
		isOpen = false
		val panel = binding.panelLayout
		panel.animate().cancel()
		if(!animate)
		{
			root.isGone = true
			return
		}
		panel.animate().run { if(atSide == true) translationX(panel.width.toFloat()) else translationY(panel.height.toFloat()) }
			.setDuration(180).withEndAction { if(!isOpen) root.isGone = true }.start()
	}

	private fun head(title: String, count: String? = null, progress: Float? = null, @StringRes button: Int? = null, onButton: () -> Unit = {})
	{
		binding.titleTextView.text = title
		binding.countTextView.text = count
		binding.countTextView.isVisible = count != null
		binding.totalProgressBar.isVisible = progress != null
		binding.totalProgressBar.max = 1000
		binding.totalProgressBar.progress = ((progress ?: 0f) * 1000).toInt()
		binding.headButton.isVisible = button != null
		button?.let { binding.headButton.setText(it) }
		binding.headButton.setOnClickListener { onButton() }
	}

	fun showLoading()
	{
		head(context.getString(R.string.trophies_title))
		message(context.getString(R.string.trophies_loading), null) {}
	}

	/** In place of the trophies, with a button if there is something to do about it */
	fun showMessage(@StringRes text: Int, @StringRes button: Int? = null, onButton: () -> Unit = {})
	{
		head(context.getString(R.string.trophies_title))
		message(context.getString(text), button, onButton)
	}

	fun showNoTrophies(game: RecentGame, otherGames: Boolean)
	{
		head(game.name, button = R.string.trophies_other_game.takeIf { otherGames }) { onChooseGame() }
		message(context.getString(R.string.trophies_none, game.name), null) {}
	}

	private fun message(text: String, @StringRes button: Int?, onButton: () -> Unit)
	{
		binding.listRecyclerView.isGone = true
		binding.messageScrollView.isVisible = true
		binding.messageTextView.text = text
		binding.messageButton.isVisible = button != null
		button?.let { binding.messageButton.setText(it) }
		binding.messageButton.setOnClickListener { onButton() }
		focus(if(button != null) binding.messageButton else binding.headButton)
	}

	fun showTrophies(game: GameTrophies, otherGames: Boolean)
	{
		head(game.name, context.getString(R.string.trophies_earned, game.earned, game.total),
			if(game.total > 0) game.earned.toFloat() / game.total else 0f,
			R.string.trophies_other_game.takeIf { otherGames }) { onChooseGame() }
		val sections = game.sections()
		list(listOf(R.string.trophies_near to sections.near, R.string.trophies_open to sections.open, R.string.trophies_done to sections.earned)
			.filter { it.second.isNotEmpty() }
			.flatMap { (heading, trophies) -> listOf(Item.Heading(context.getString(heading))) + trophies.map { Item.OfTrophy(it) } })
	}

	fun showGames(games: List<RecentGame>, current: RecentGame?)
	{
		head(context.getString(R.string.trophies_choose_game), context.getString(R.string.trophies_choose_game_hint),
			button = R.string.trophies_back) { onBackToTrophies() }
		list(games.map { Item.OfGame(it, it == current) })
	}

	private fun list(items: List<Item>)
	{
		// The same trophies again, for example after a look at the news: stay where the player was
		val same = binding.listRecyclerView.isVisible && adapter.items == items
		binding.messageScrollView.isGone = true
		binding.listRecyclerView.isVisible = true
		if(same)
			return
		adapter.items = items
		adapter.revealed.clear()
		@Suppress("NotifyDataSetChanged")
		adapter.notifyDataSetChanged()
		binding.listRecyclerView.scrollToPosition(0)
		val first = items.indexOfFirst { it !is Item.Heading }
		binding.listRecyclerView.post { focus(binding.listRecyclerView.findViewHolderForAdapterPosition(first)?.itemView) }
	}

	/** For a controller, which needs a place to start. Touch does not show focus. */
	private fun focus(view: View?)
	{
		if(isOpen && !root.isInTouchMode && view?.isVisible == true)
			view.requestFocus()
	}

	private sealed class Item
	{
		data class Heading(val text: String): Item()
		data class OfTrophy(val trophy: Trophy): Item()
		data class OfGame(val game: RecentGame, val current: Boolean): Item()
	}

	private class HeadingHolder(val text: TextView): RecyclerView.ViewHolder(text)
	private class RowHolder(val row: ItemTrophyBinding): RecyclerView.ViewHolder(row.root)

	private inner class Adapter: RecyclerView.Adapter<RecyclerView.ViewHolder>()
	{
		var items: List<Item> = emptyList()
		/** Hidden trophies the player wanted to see */
		val revealed = mutableSetOf<Int>()

		override fun getItemCount() = items.size
		override fun getItemViewType(position: Int) = if(items[position] is Item.Heading) R.layout.item_trophy_heading else R.layout.item_trophy

		override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder
		{
			val inflater = LayoutInflater.from(parent.context)
			return if(viewType == R.layout.item_trophy_heading) HeadingHolder(inflater.inflate(viewType, parent, false) as TextView)
				else RowHolder(ItemTrophyBinding.inflate(inflater, parent, false))
		}

		override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int)
		{
			when(val item = items[position])
			{
				is Item.Heading -> (holder as HeadingHolder).text.text = item.text
				is Item.OfTrophy -> bind((holder as RowHolder), item.trophy)
				is Item.OfGame -> bind((holder as RowHolder).row, item)
			}
		}

		private fun bind(holder: RowHolder, trophy: Trophy)
		{
			val row = holder.row
			val secret = trophy.isSecret && trophy.id !in revealed
			row.gradeImageView.isVisible = true
			row.gradeImageView.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, when(trophy.grade)
			{
				Trophy.Grade.BRONZE -> R.color.ch_bronze
				Trophy.Grade.SILVER -> R.color.ch_silver
				Trophy.Grade.GOLD -> R.color.ch_gold
				Trophy.Grade.PLATINUM -> R.color.ch_platinum
			}))
			row.nameTextView.text = if(secret) context.getString(R.string.trophies_secret) else trophy.name
			row.detailTextView.text = if(secret) context.getString(R.string.trophies_secret_show) else trophy.detail
			row.detailTextView.isVisible = row.detailTextView.text.isNotEmpty()
			val progress = trophy.progress?.takeIf { !trophy.earned && !secret && it > 0f }
			row.progressBar.isVisible = progress != null
			row.progressBar.progress = ((progress ?: 0f) * 1000).toInt()
			val number = NumberFormat.getIntegerInstance()
			row.sideTextView.text = when
			{
				progress != null -> context.getString(R.string.trophies_count, number.format(trophy.count), number.format(trophy.target))
				trophy.earnedByPercent != null -> context.getString(R.string.trophies_rate, rate(trophy.earnedByPercent))
				else -> ""
			}
			row.sideTextView.isVisible = row.sideTextView.text.isNotEmpty()
			val grade = context.getString(when(trophy.grade)
			{
				Trophy.Grade.BRONZE -> R.string.trophies_grade_bronze
				Trophy.Grade.SILVER -> R.string.trophies_grade_silver
				Trophy.Grade.GOLD -> R.string.trophies_grade_gold
				Trophy.Grade.PLATINUM -> R.string.trophies_grade_platinum
			})
			row.root.contentDescription = listOf(grade, row.nameTextView.text, row.detailTextView.text, row.sideTextView.text)
				.filter { it.isNotEmpty() }.joinToString(". ")
			if(secret)
				row.root.setOnClickListener {
					revealed += trophy.id
					holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }?.let { bind(holder, trophy) }
				}
			else
			{
				row.root.setOnClickListener(null)
				row.root.isClickable = false
			}
		}

		private fun bind(row: ItemTrophyBinding, item: Item.OfGame)
		{
			row.gradeImageView.isGone = true
			row.nameTextView.text = item.game.name
			row.detailTextView.isGone = true
			row.progressBar.isGone = true
			row.sideTextView.isVisible = item.current
			row.sideTextView.setText(R.string.trophies_shown)
			row.root.contentDescription = null
			row.root.setOnClickListener { onGame(item.game) }
		}
	}

	/** 4%, but 0.3% */
	private fun rate(percent: Double): String = NumberFormat.getPercentInstance().run {
		maximumFractionDigits = if(percent < 1.0) 1 else 0
		format(percent / 100.0)
	}
}
