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
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.constraintlayout.widget.ConstraintSet.BOTTOM
import androidx.constraintlayout.widget.ConstraintSet.END
import androidx.constraintlayout.widget.ConstraintSet.START
import androidx.constraintlayout.widget.ConstraintSet.TOP
import androidx.core.content.ContextCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import com.metallic.chiaki.R
import com.metallic.chiaki.common.DiscoveredDisplayHost
import com.metallic.chiaki.common.DisplayHost
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.common.PsnDisplayHost
import com.metallic.chiaki.databinding.HomeConsoleHomeBinding

/**
 * Console home consoles screen: the chosen console with the last picture of its stream on a
 * cartridge, its name and Play, and a chip for every console. Choosing is by focus (D-pad)
 * or by a first tap; a second tap, or A, plays.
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

	init
	{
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
	private data class Arrangement(val shape: Shape, val cartridgeWidth: Int)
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
			(tiles.size + extraTiles.size) * (addTile.size + dp(8)) <= height - dp(2 * 22) -> Shape.COLUMN
			else -> Shape.TALL
		}
		val cartridge = when(shape)
		{
			Shape.TALL -> minOf(width * 3 / 4, dp(400), CartridgeView.widthFor(height * 2 / 5))
			Shape.COLUMN -> minOf(width - dp(2 * EDGE + CONSOLES + 32), dp(400), CartridgeView.widthFor(height / 2))
			Shape.LOW -> minOf(width * 2 / 5, CartridgeView.widthFor(height - addTile.size - dp(14 + 12)))
		}.coerceAtLeast(0)
		val wanted = Arrangement(shape, cartridge)
		if(wanted != arrangement)
			arrange(wanted)
	}

	/** With a console chosen, unless the window is too low for it */
	private fun showCartridge()
	{
		binding.cartridgeView.isVisible = items.getOrNull(chosenIndex) != null && arrangement.let { it == null || it.cartridgeWidth >= dp(64) }
	}

	private fun arrange(arrangement: Arrangement)
	{
		this.arrangement = arrangement
		val shape = arrangement.shape
		val parent = ConstraintSet.PARENT_ID
		val cartridge = R.id.cartridgeView
		val hero = R.id.heroLayout
		val play = R.id.actionsLayout
		val consoles = R.id.tilesScrollView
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
				constrainWidth(cartridge, arrangement.cartridgeWidth + dp(2 * EDGE))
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
		// The row scrolls out to the edges of the screen
		val edge = if(shape == Shape.COLUMN) 0 else dp(EDGE)
		binding.tilesScrollView.setPadding(edge, 0, edge, 0)
		binding.tilesLayout.orientation = if(shape == Shape.COLUMN) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
		binding.heroNameTextView.textSize = when(shape) { Shape.TALL -> 48f; Shape.COLUMN -> 60f; Shape.LOW -> 36f }
		scrolledTo = null
		layoutTiles()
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
		binding.heroNameTextView.text = status.name
		val lumen = ContextCompat.getColor(activity, if(status.light == ConsoleLight.STANDBY) R.color.ch_standby else R.color.ch_lumen)
		binding.heroStateTextView.text = SpannableStringBuilder().apply {
			// With the picture, how the console is reached only matters if something is in the way
			val left = picture?.takeIf { status.light != ConsoleLight.OFF }
			val state = if(left != null && item.first is DiscoveredDisplayHost && status.light == ConsoleLight.ON)
				activity.getString(R.string.home_ready_here) else status.state
			append(state, ForegroundColorSpan(lumen), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			if(left != null)
				append("\n").append(LastPictures.leftText(activity, left.takenAtMs))
			else
				append(". ").append(status.route)
		}
		binding.heroAppTextView.text = status.app
		binding.heroAppTextView.isVisible = status.app != null
		binding.primaryButton.text = status.action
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
			actions.play(item.first)
	}

	override fun setDiscoveryActive(active: Boolean)
	{
		binding.findButton.alpha = if(active) 1f else 0.6f
		binding.findButton.contentDescription = activity.getString(if(active) R.string.home_find_on_network_on else R.string.home_find_on_network_off)
	}

	override fun setPsnSignedIn(signedIn: Boolean)
	{
		// Only worth saying when something is missing
		binding.accountTextView.isInvisible = signedIn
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
			actions.addConsole(addTile)
			return true
		}
		return false
	}

	companion object
	{
		/** Space at the sides, and the width of the column of consoles, in dp */
		private const val EDGE = 24
		private const val CONSOLES = 220
	}
}
