// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.app.Activity
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.constraintlayout.widget.ConstraintSet.BOTTOM
import androidx.constraintlayout.widget.ConstraintSet.END
import androidx.constraintlayout.widget.ConstraintSet.START
import androidx.constraintlayout.widget.ConstraintSet.TOP
import androidx.core.content.ContextCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.metallic.chiaki.R
import com.metallic.chiaki.common.DiscoveredDisplayHost
import com.metallic.chiaki.common.DisplayHost
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.common.PsnDisplayHost
import com.metallic.chiaki.databinding.HomeConsoleHomeBinding
import com.metallic.chiaki.games.ConsoleGame
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Console home consoles screen: the chosen console with the last picture of its stream on a
 * cartridge, its name and Play, and a chip for every console. When PSN lists the games of the
 * console, they take the place of the chips, and the consoles move into a menu at the top.
 * Choosing is by focus (D-pad) or by a first tap; a second tap, or A, plays.
 */
class ConsoleHomeScreen(activity: Activity, actions: HomeActions): HomeScreen(activity, actions)
{
	private val binding = HomeConsoleHomeBinding.inflate(LayoutInflater.from(activity))
	override val root: View get() = binding.root
	override val contentView: View get() = binding.contentScrollView

	private var items: List<Pair<DisplayHost, ConsoleStatus>> = emptyList()
	private val tiles = mutableListOf<ConsoleChipView>()
	private val addTile = ConsoleChipView(activity).also {
		it.glyph = ContextCompat.getDrawable(activity, R.drawable.ic_look_add)?.mutate()?.apply { setTint(ContextCompat.getColor(activity, R.color.ch_lumen)) }
		it.contentDescription = activity.getString(R.string.home_add_tile)
	}
	/** Games from the cloud, between the consoles and the add tile */
	private val cloudTile = actions.openCloud?.let {
		ConsoleChipView(activity).also { tile ->
			tile.glyph = ContextCompat.getDrawable(activity, R.drawable.ic_look_cloud)
			tile.contentDescription = activity.getString(R.string.cloud_title)
		}
	}
	/** The tiles after the consoles */
	private val extraTiles = listOfNotNull(cloudTile, addTile)
	/** Key of the chosen console, or null for one of the extra tiles */
	private var chosenKey: String? = null
	/** Which of the extra tiles is chosen, when chosenKey is null */
	private var chosenExtra = extraTiles.size - 1
	private var chosenIndex = extraTiles.size - 1
	private var hostsSet = false

	private val scope = (activity as LifecycleOwner).lifecycleScope
	/** The games of every console, see setGames */
	private var games: Map<String, List<ConsoleGame>> = emptyMap()
	private var gamesNeedSignIn = false
	private var signedIn = true
	private val rail = actions.pictures?.let { GameRailAdapter(scope, it, this::chooseGame, this::primaryAction) }
	/** The title id of the chosen game, or null for the console itself */
	private var chosenTitle: String? = null
	private var artworkJob: Job? = null
	/** Which game gameFrameView shows */
	private var framed: ConsoleGame? = null

	private fun gamesOf(item: Pair<DisplayHost, ConsoleStatus>?): List<ConsoleGame> =
		if(rail == null || item == null || !item.first.isPS5) emptyList()
		else LastPictures.keyOf(item.first.registeredHost)?.let { games[it] } ?: emptyList()

	/** The games in the row now; empty while it shows the consoles */
	private var shelf: List<ConsoleGame> = emptyList()
	private val chosenGame get() = shelf.firstOrNull { it.titleId == chosenTitle }

	init
	{
		binding.gamesRecyclerView.layoutManager = LinearLayoutManager(activity, LinearLayoutManager.HORIZONTAL, false)
		binding.gamesRecyclerView.itemAnimator = null
		binding.gamesRecyclerView.adapter = rail
		binding.consoleButton.setOnClickListener { chooseConsole(it) }
		binding.findButton.setOnClickListener { actions.toggleDiscovery() }
		binding.settingsButton.setOnClickListener { actions.openSettings() }
		binding.secondaryButton.setOnClickListener {
			if(items.getOrNull(chosenIndex) == null && !cloudChosen) actions.openSettings() else actions.openStreamSettings()
		}
		extraTiles.forEachIndexed { i, tile ->
			setupTile(tile) { items.size + i }
			binding.tilesLayout.addView(tile)
		}
		binding.root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
			v.post { arrangeForSize() }
		}
		show()
	}

	/**
	 * TALL: cartridge and name in the open middle, Play and the row of consoles within reach of the
	 * thumbs. COLUMN: the same with the consoles in a column at the right, if all of them fit.
	 * LOW: the cartridge at the left, name and Play beside it, the row of consoles below.
	 */
	private enum class Shape { TALL, COLUMN, LOW }
	/** cardSize: of a game in the row, or 0 with the row of consoles */
	private data class Arrangement(val shape: Shape, val cartridgeWidth: Int, val frameWidth: Int, val cardSize: Int)
	private var arrangement: Arrangement? = null

	private fun arrangeForSize()
	{
		val width = binding.root.width
		if(width == 0)
			return
		val height = binding.contentScrollView.run { height - paddingTop - paddingBottom } - dp(64)
		val shape = when
		{
			width < dp(600) -> Shape.TALL
			binding.root.height < dp(480) -> Shape.LOW
			shelf.isEmpty() && (tiles.size + extraTiles.size) * (addTile.size + dp(8)) <= height - dp(2 * 22) -> Shape.COLUMN
			else -> Shape.TALL
		}
		val cardSize = if(shelf.isEmpty()) 0 else dp(if(shape == Shape.LOW) (if(height < dp(TIGHT)) 82 else 98) else if(width < dp(600)) 122 else 146)
		val rowHeight = if(shelf.isEmpty()) addTile.size else cardSize
		val cartridge = when(shape)
		{
			Shape.TALL -> minOf(width * 3 / 4, dp(400), CartridgeView.widthFor(height * 2 / 5))
			Shape.COLUMN -> minOf(width - dp(2 * EDGE + CONSOLES + 32), dp(400), CartridgeView.widthFor(height / 2))
			Shape.LOW -> minOf(width * 2 / 5, CartridgeView.widthFor(height - rowHeight - dp(14 + 12)))
		}.coerceAtLeast(0)
		// As high as the cartridge, but wider
		val frame = if(shelf.isEmpty()) 0 else minOf(CartridgeView.heightFor(cartridge) * 16 / 9, if(shape == Shape.LOW) width * 2 / 5 else width - dp(2 * EDGE))
		val wanted = Arrangement(shape, cartridge, frame, cardSize)
		if(wanted != arrangement)
			arrange(wanted)
	}

	/** With a console chosen, unless the window is too low for it */
	private fun showCartridge()
	{
		binding.pictureLayout.isVisible = items.getOrNull(chosenIndex) != null && arrangement.let { it == null || it.cartridgeWidth >= dp(64) }
		// Both keep their place, so that nothing jumps between a game and the console
		binding.cartridgeView.isInvisible = chosenGame != null
		binding.gameFrameView.visibility = if(shelf.isEmpty()) View.GONE else if(chosenGame == null) View.INVISIBLE else View.VISIBLE
	}

	private fun arrange(arrangement: Arrangement)
	{
		this.arrangement = arrangement
		val shape = arrangement.shape
		val parent = ConstraintSet.PARENT_ID
		val cartridge = R.id.pictureLayout
		val hero = R.id.heroLayout
		val play = R.id.actionsLayout
		val withGames = arrangement.cardSize > 0
		binding.tilesScrollView.isVisible = !withGames
		binding.gamesRecyclerView.isVisible = withGames
		// The row at the bottom, or the column at the right
		val consoles = if(withGames) R.id.gamesRecyclerView else R.id.tilesScrollView
		val wrap = ConstraintSet.WRAP_CONTENT
		val fill = ConstraintSet.MATCH_CONSTRAINT
		ConstraintSet().apply {
			clone(binding.stageLayout)
			for(id in listOf(cartridge, hero, play, consoles))
			{
				val visible = getVisibility(id)
				clear(id)
				setVisibility(id, visible)
				constrainHeight(id, wrap)
				constrainWidth(id, fill)
			}
			// From the edge of the screen, in TALL to the other one
			if(shape != Shape.TALL)
				constrainWidth(cartridge, maxOf(arrangement.cartridgeWidth, arrangement.frameWidth) + dp(2 * EDGE))
			else
				connect(cartridge, END, parent, END)
			connect(cartridge, START, parent, START)
			connect(cartridge, TOP, parent, TOP)
			if(shape == Shape.LOW)
			{
				connect(cartridge, BOTTOM, consoles, TOP, dp(14))
				for(id in listOf(hero, play))
				{
					connect(id, START, cartridge, END, dp(16))
					setGoneMargin(id, START, dp(EDGE))
					connect(id, END, parent, END, dp(EDGE))
				}
				connect(hero, TOP, parent, TOP)
				connect(hero, BOTTOM, play, TOP)
				connect(play, TOP, hero, BOTTOM, dp(12))
				connect(play, BOTTOM, consoles, TOP, dp(14))
				setVerticalChainStyle(hero, ConstraintSet.CHAIN_PACKED)
			}
			else
			{
				val column = shape == Shape.COLUMN
				connect(cartridge, BOTTOM, hero, TOP)
				connect(hero, TOP, cartridge, BOTTOM, dp(12))
				connect(hero, BOTTOM, play, TOP, dp(24))
				setVerticalChainStyle(cartridge, ConstraintSet.CHAIN_PACKED)
				for(id in listOf(hero, play))
				{
					connect(id, START, parent, START, dp(EDGE))
					if(column)
						connect(id, END, consoles, START, dp(32))
					else
						connect(id, END, parent, END, dp(EDGE))
					setHorizontalBias(id, 0f)
				}
				if(column)
					connect(play, BOTTOM, parent, BOTTOM, dp(22))
				else
					connect(play, BOTTOM, consoles, TOP, dp(22))
			}
			constrainMaxWidth(play, dp(420))
			setHorizontalBias(play, 0f)
			connect(consoles, END, parent, END, if(shape == Shape.COLUMN) dp(EDGE) else 0)
			connect(consoles, BOTTOM, parent, BOTTOM, dp(if(shape == Shape.LOW) 12 else 22))
			if(shape == Shape.COLUMN)
			{
				constrainWidth(consoles, dp(CONSOLES))
				connect(consoles, TOP, parent, TOP)
			}
			else
				connect(consoles, START, parent, START)
			applyTo(binding.stageLayout)
		}
		binding.cartridgeView.cartridgeWidth = arrangement.cartridgeWidth
		showCartridge()
		binding.cartridgeView.cartridgeStart = dp(EDGE)
		binding.gameFrameView.updateLayoutParams<FrameLayout.LayoutParams> {
			width = arrangement.frameWidth
			height = arrangement.frameWidth * 9 / 16
			marginStart = dp(EDGE)
		}
		rail?.cardSize = arrangement.cardSize
		// The cards have space for a ring around them
		binding.gamesRecyclerView.setPadding(dp(EDGE - 5), 0, dp(EDGE - 5), 0)
		// The row scrolls out to the edges of the screen
		val edge = if(shape == Shape.COLUMN) 0 else dp(EDGE)
		binding.tilesScrollView.setPadding(edge, 0, edge, 0)
		binding.tilesLayout.orientation = if(shape == Shape.COLUMN) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
		showNameSize()
		scrolledTo = null
		layoutTiles()
	}

	/** Names of games can be much longer than those of consoles */
	private fun showNameSize()
	{
		val normal = when(arrangement?.shape) { Shape.COLUMN -> 60f; Shape.LOW -> if(arrangement?.cardSize == dp(82)) 28f else 36f; else -> 48f }
		val name = binding.heroNameTextView
		val long = chosenGame != null && name.text.length > 14
		name.maxLines = if(long) 2 else 1
		name.textSize = if(long) normal * 0.62f else normal
		name.setLineSpacing(0f, if(long) 0.9f else 1f)
	}

	private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()

	/** The chip the row was last scrolled to */
	private var scrolledTo: View? = null

	private fun layoutTiles()
	{
		val column = arrangement?.shape == Shape.COLUMN
		val all = tiles + extraTiles
		all.forEachIndexed { i, tile ->
			val console = i < tiles.size
			val fill = LinearLayout.LayoutParams.MATCH_PARENT
			tile.layoutParams = when
			{
				column -> LinearLayout.LayoutParams(if(console) fill else tile.size, tile.size)
				console -> LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, tile.size, 1f)
				else -> LinearLayout.LayoutParams(tile.size, tile.size)
			}.apply {
				if(i > 0 && column)
					topMargin = dp(8)
				else if(i > 0)
					marginStart = dp(8)
			}
		}
	}

	/** Which picture is shown, and the state of LastPictures it was loaded in */
	private var pictureShown: Pair<String?, Int?>? = null
	private var picture: LastPicture? = null

	private fun showPicture(key: String?)
	{
		val wanted = key to LastPictures.changes.value
		if(wanted == pictureShown)
			return
		val sameConsole = key == pictureShown?.first
		pictureShown = wanted
		if(key == null)
			return setPicture(null)
		if(!sameConsole)
			picture = null
		LastPictures.load(activity, key) {
			if(pictureShown == wanted)
			{
				setPicture(it)
				show()
			}
		}
	}

	private fun setPicture(picture: LastPicture?)
	{
		this.picture = picture
	}

	override fun refresh() = show()

	override fun setGames(games: Map<String, List<ConsoleGame>>)
	{
		if(games == this.games)
			return
		this.games = games
		show()
	}

	override fun setGamesNeedSignIn(needed: Boolean)
	{
		gamesNeedSignIn = needed
		showAccount()
	}

	/** Puts the games of the chosen console in the row, or the consoles if there are none */
	private fun showShelf(item: Pair<DisplayHost, ConsoleStatus>?)
	{
		val wanted = gamesOf(item)
		if(item != null)
			rail?.show(item.second.name, item.second.light, picture?.bitmap, wanted)
		if(wanted == shelf)
			return
		val hadFocus = binding.tilesScrollView.hasFocus() || binding.gamesRecyclerView.hasFocus()
		shelf = wanted
		if(chosenGame == null)
			chosenTitle = null
		val position = shelf.indexOfFirst { it.titleId == chosenTitle } + 1
		rail?.choose(position)
		showAccount()
		arrangeForSize()
		// The view with the focus is gone
		if(hadFocus)
			binding.root.post {
				if(shelf.isEmpty()) (tiles + extraTiles).getOrNull(chosenIndex)?.requestFocus()
				else binding.gamesRecyclerView.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
			}
	}

	private fun chooseGame(position: Int)
	{
		chosenTitle = shelf.getOrNull(position - 1)?.titleId
		rail?.choose(position)
		binding.gamesRecyclerView.smoothScrollToPosition(position)
		show()
	}

	/** The consoles, while the games are in their place */
	private fun chooseConsole(source: View)
	{
		val names = items.map { it.second.name } + activity.getString(R.string.home_add_console)
		MaterialAlertDialogBuilder(activity)
			.setTitle(R.string.home_games_choose_console)
			.setItems(names.toTypedArray()) { _, which ->
				if(which < items.size)
				{
					chosenTitle = null
					choose(which)
				}
				else
					actions.addConsole(source)
			}
			.setNegativeButton(android.R.string.cancel) { _, _ -> }
			.show()
	}

	private fun showArtwork(game: ConsoleGame?)
	{
		if(game == framed)
			return
		framed = game
		artworkJob?.cancel()
		val pictures = actions.pictures
		if(game == null || pictures == null)
			return
		binding.gameFrameView.showLoading()
		artworkJob = scope.launch {
			// Not for every game on the way when somebody runs through the row
			delay(120)
			val artwork = pictures.artwork(game)
			binding.gameFrameView.show(if(artwork == null) pictures.cover(game) else null, artwork)
		}
	}

	private val cloudChosen get() = cloudTile != null && chosenIndex == items.size

	private fun setupTile(tile: ConsoleChipView, index: () -> Int)
	{
		tile.setOnFocusChangeListener { _, hasFocus ->
			if(hasFocus)
				choose(index())
			tile.invalidate()
		}
		tile.setOnClickListener {
			val i = index()
			if(i != chosenIndex)
				choose(i)
			else
				primaryAction(it)
		}
	}

	override fun setHosts(hosts: List<DisplayHost>)
	{
		items = hosts.map { it to statusOf(it) }
		// One chip per console, then the add button
		val oldCount = tiles.size
		while(tiles.size < items.size)
		{
			val tile = ConsoleChipView(activity)
			val index = tiles.size
			setupTile(tile) { index }
			if(tiles.isEmpty() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
				tile.isFocusedByDefault = true
			tiles += tile
			binding.tilesLayout.addView(tile, tiles.size - 1)
		}
		while(tiles.size > items.size)
			binding.tilesLayout.removeView(tiles.removeAt(tiles.size - 1))
		if(tiles.size != oldCount)
			layoutTiles()
		arrangeForSize()
		items.forEachIndexed { i, (_, status) ->
			tiles[i].light = status.light
			if(tiles[i].text.toString() != status.name)
				tiles[i].text = status.name
			tiles[i].contentDescription = "${status.name}. ${status.state}"
		}
		val keyIndex = items.indexOfFirst { it.second.key == chosenKey }
		chosenIndex = when
		{
			chosenKey == null && hostsSet -> items.size + chosenExtra
			keyIndex >= 0 -> keyIndex
			items.isEmpty() -> chosenExtra
			else -> 0
		}
		chosenKey = items.getOrNull(chosenIndex)?.second?.key
		show()
		if(!hostsSet && items.isNotEmpty())
		{
			hostsSet = true
			binding.tilesLayout.post { tiles.firstOrNull()?.requestFocus() }
		}
	}

	private fun choose(index: Int)
	{
		if(index == chosenIndex && hostsSet)
			return show()
		chosenIndex = index
		chosenKey = items.getOrNull(index)?.second?.key
		if(chosenKey == null)
			chosenExtra = (index - items.size).coerceIn(extraTiles.indices)
		show()
	}

	private fun show()
	{
		val all = tiles + extraTiles
		val index = chosenIndex.coerceIn(all.indices)
		all.forEachIndexed { i, tile -> tile.chosen = i == index }
		// Only when another chip is chosen: the player may have scrolled the row
		val shownTile = all.getOrNull(index)
		if(shownTile !== scrolledTo) shownTile?.let { tile ->
			scrolledTo = tile
			binding.tilesScrollView.post {
				binding.tilesScrollView.smoothScrollTo((tile.left - dp(48)).coerceAtLeast(0), 0)
			}
		}
		val item = items.getOrNull(index)
		showPicture(LastPictures.keyOf(item?.first?.registeredHost))
		showShelf(item)
		val game = chosenGame
		showArtwork(game)
		showCartridge()
		// While the picture of another console is read, there is no cartridge
		item?.let { (_, status) -> binding.cartridgeView.show(picture?.bitmap, status.light) }
		binding.secondaryButton.contentDescription = null
		if(item == null)
			binding.primaryButton.setOnClickListener { primaryAction(it) }
		if(item == null && cloudChosen)
		{
			binding.ambientView.warm = false
			binding.heroNameTextView.setText(R.string.cloud_title)
			binding.heroStateTextView.setText(R.string.cloud_tile_body)
			binding.heroAppTextView.isVisible = false
			binding.primaryButton.setText(R.string.cloud_browse)
			binding.secondaryButton.setText(R.string.action_stream_settings)
			binding.optionsButton.isVisible = false
			return
		}
		if(item == null)
		{
			// The add tile, or no consoles yet
			binding.ambientView.warm = false
			binding.heroNameTextView.setText(if(items.isEmpty()) R.string.home_empty_title else R.string.home_add_console)
			binding.heroStateTextView.setText(R.string.home_empty_body)
			binding.heroAppTextView.isVisible = false
			binding.primaryButton.setText(R.string.home_add_console)
			binding.secondaryButton.setText(R.string.home_settings)
			binding.optionsButton.isVisible = false
			return
		}
		val (_, status) = item
		binding.ambientView.warm = status.light == ConsoleLight.STANDBY
		binding.consoleButton.text = status.name
		binding.consoleButton.contentDescription = activity.getString(R.string.home_games_choose_console) + ", " + status.name
		binding.heroNameTextView.text = game?.name ?: status.name
		showNameSize()
		val lumen = ContextCompat.getColor(activity, if(status.light == ConsoleLight.STANDBY) R.color.ch_standby else R.color.ch_lumen)
		binding.heroStateTextView.text = SpannableStringBuilder().apply {
			// With the picture, how the console is reached only matters if something is in the way
			val left = picture?.takeIf { status.light != ConsoleLight.OFF && game == null }
			val state = if(left != null && item.first is DiscoveredDisplayHost && status.light == ConsoleLight.ON)
				activity.getString(R.string.home_ready_here) else status.state
			append(state, ForegroundColorSpan(lumen), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			if(left != null)
				append("\n").append(LastPictures.leftText(activity, left.takenAtMs))
			else if(game?.playedAtMs != null)
				append("\n").append(LastPictures.playedText(activity, game.playedAtMs))
			else
				append(". ").append(status.route)
		}
		binding.heroAppTextView.text = status.app
		binding.heroAppTextView.isVisible = status.app != null
		binding.primaryButton.text = when
		{
			game == null || game != shelf.first() -> status.action
			status.light == ConsoleLight.STANDBY -> activity.getString(R.string.home_game_wake_continue)
			else -> activity.getString(R.string.home_game_continue)
		}
		val preferences = Preferences(activity)
		val atHome = activity.getString(preferences.resolution.title)
		val overPsn = activity.getString(preferences.remoteResolution.title)
		val quality = if(item.first is PsnDisplayHost) overPsn else atHome
		if(item.first is PsnDisplayHost && item.first.isRegistered && atHome != overPsn)
		{
			// Play finds out which way it connects, see MainActivity.lookThenConnect
			binding.secondaryButton.setText(R.string.home_quality_short)
			binding.secondaryButton.contentDescription = activity.getString(R.string.home_quality_both, atHome, overPsn)
		}
		else
		{
			binding.secondaryButton.text = quality
			binding.secondaryButton.contentDescription = activity.getString(R.string.home_quality, quality)
		}
		binding.optionsButton.isVisible = status.hasOptions
		binding.optionsButton.contentDescription = activity.getString(R.string.home_console_options, status.name)
		binding.optionsButton.setOnClickListener { actions.options(item.first, it) }
		binding.primaryButton.setOnClickListener { primaryAction(it) }
	}

	private fun primaryAction(source: View)
	{
		val item = items.getOrNull(chosenIndex)
		if(item == null && cloudChosen)
			actions.openCloud?.invoke()
		else if(item == null)
			actions.addConsole(source)
		else
			chosenGame?.let { actions.playGame(item.first, it, shelf.first()) } ?: actions.play(item.first)
	}

	override fun setDiscoveryActive(active: Boolean)
	{
		binding.findButton.alpha = if(active) 1f else 0.6f
		binding.findButton.contentDescription = activity.getString(if(active) R.string.home_find_on_network_on else R.string.home_find_on_network_off)
	}

	override fun setPsnSignedIn(signedIn: Boolean)
	{
		this.signedIn = signedIn
		showAccount()
	}

	/** Only worth saying when something is missing */
	private fun showAccount()
	{
		val text = binding.accountTextView
		binding.consoleButton.isVisible = shelf.isNotEmpty()
		text.isInvisible = shelf.isNotEmpty() || signedIn && !gamesNeedSignIn
		text.setText(if(signedIn && gamesNeedSignIn) R.string.home_games_sign_in else R.string.home_psn_signed_out)
		text.setOnClickListener { actions.signIn() }
		text.isFocusable = !text.isInvisible
	}

	override fun setControllerConnected(connected: Boolean)
	{
		binding.hintTextView.isVisible = connected && items.size + extraTiles.size > 2
	}

	override fun onKeyDown(keyCode: Int): Boolean
	{
		if(isOptionsKey(keyCode))
		{
			val item = items.getOrNull(chosenIndex) ?: return false
			if(!item.second.hasOptions)
				return false
			actions.options(item.first, binding.optionsButton)
			return true
		}
		if(isAddKey(keyCode))
		{
			actions.addConsole(if(shelf.isEmpty()) addTile else binding.consoleButton)
			return true
		}
		return false
	}

	companion object
	{
		/** Below the top row, with games: too low for cards and a name of the usual size */
		private const val TIGHT = 312
		/** Space at the sides, and the width of the column of consoles, in dp */
		private const val EDGE = 24
		private const val CONSOLES = 220
	}
}
