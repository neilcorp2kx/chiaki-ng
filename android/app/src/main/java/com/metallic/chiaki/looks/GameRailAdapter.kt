// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.metallic.chiaki.R
import com.metallic.chiaki.games.ConsoleGame
import com.metallic.chiaki.games.GamePictures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The row of games: first the console itself, to connect to whatever runs there, then the games played lately */
class GameRailAdapter(
	private val scope: CoroutineScope,
	private val pictures: GamePictures,
	/** Position 0 is the console */
	private val onChoose: (Int) -> Unit,
	private val onPlay: (View) -> Unit): RecyclerView.Adapter<GameRailAdapter.Holder>()
{
	class Holder(val card: GameCardView): RecyclerView.ViewHolder(card)
	{
		var job: Job? = null
	}

	private var row: RecyclerView? = null
	private var consoleName = ""
	private var consoleLight = ConsoleLight.OFF
	private var lastPicture: Bitmap? = null
	var games: List<ConsoleGame> = emptyList()
		private set
	var chosen = 0
		private set

	/** Of a card with the space for its ring, in pixels */
	var cardSize = 0
		set(value)
		{
			if(field == value)
				return
			field = value
			@Suppress("NotifyDataSetChanged")
			notifyDataSetChanged()
		}

	fun show(name: String, light: ConsoleLight, picture: Bitmap?, games: List<ConsoleGame>)
	{
		val consoleChanged = name != consoleName || light != consoleLight || picture !== lastPicture
		consoleName = name
		consoleLight = light
		lastPicture = picture
		if(games != this.games)
		{
			this.games = games
			@Suppress("NotifyDataSetChanged")
			notifyDataSetChanged()
		}
		else if(consoleChanged)
			// Not notifyItemChanged(): that would take the focus from the card
			(row?.findViewHolderForAdapterPosition(0) as? Holder)?.let { showConsole(it.card) }
	}

	fun choose(position: Int)
	{
		chosen = position
		val row = row ?: return
		for(i in 0 until row.childCount)
		{
			val holder = row.getChildViewHolder(row.getChildAt(i)) as Holder
			holder.card.chosen = holder.bindingAdapterPosition == position
		}
	}

	override fun onAttachedToRecyclerView(recyclerView: RecyclerView)
	{
		row = recyclerView
	}

	override fun onDetachedFromRecyclerView(recyclerView: RecyclerView)
	{
		row = null
	}

	override fun getItemCount() = games.size + 1

	override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder
	{
		val holder = Holder(GameCardView(parent.context))
		holder.card.setOnFocusChangeListener { card, hasFocus ->
			if(hasFocus && holder.bindingAdapterPosition != RecyclerView.NO_POSITION)
				onChoose(holder.bindingAdapterPosition)
			card.invalidate()
		}
		holder.card.setOnClickListener {
			val position = holder.bindingAdapterPosition
			if(position == chosen)
				onPlay(it)
			else if(position != RecyclerView.NO_POSITION)
				onChoose(position)
		}
		return holder
	}

	override fun onBindViewHolder(holder: Holder, position: Int)
	{
		holder.job?.cancel()
		holder.card.layoutParams = RecyclerView.LayoutParams(cardSize, cardSize)
		holder.card.chosen = position == chosen
		if(position == 0)
			return showConsole(holder.card)
		val game = games[position - 1]
		holder.card.contentDescription = game.name
		holder.card.showGame(game.name, null)
		holder.job = scope.launch { pictures.cover(game)?.let { holder.card.showGame(game.name, it) } }
	}

	override fun onViewRecycled(holder: Holder)
	{
		holder.job?.cancel()
	}

	private fun showConsole(card: GameCardView)
	{
		card.contentDescription = card.context.getString(R.string.home_games_console, consoleName)
		card.showConsole(consoleName, consoleLight, lastPicture)
	}
}
