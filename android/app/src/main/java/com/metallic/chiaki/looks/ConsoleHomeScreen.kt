// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.app.Activity
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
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
 * Console home consoles screen: the last picture of the chosen console's stream fills the
 * screen, with its name and Play over it and a chip for every console. Choosing is by focus (D-pad)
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
		arrange(wide = false, column = false)
		binding.root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
			v.post { arrangeForSize() }
			placePicture()
		}
		binding.bottomLayout.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placePicture() }
		binding.contentScrollView.setOnScrollChangeListener { _, _, _, _, _ -> placePicture() }
		show()
	}

	private var wide = false
	private var column = false

	private fun arrangeForSize()
	{
		if(binding.root.width == 0)
			return
		val wide = binding.root.width >= dp(600)
		val room = binding.contentScrollView.run { height - paddingTop - paddingBottom } - dp(64 + 24 + 22)
		val column = wide && (tiles.size + extraTiles.size) * (addTile.size + dp(8)) <= room
		if(wide != this.wide || column != this.column)
			arrange(wide, column)
	}

	/**
	 * Narrow: the consoles in a row below Play. Wide: at the right, with Play at the left, in a
	 * column if all of them fit, so that Play never moves off the screen.
	 */
	private fun arrange(wide: Boolean, column: Boolean)
	{
		this.wide = wide
		this.column = column
		val match = LinearLayout.LayoutParams.MATCH_PARENT
		val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
		binding.bottomLayout.orientation = if(wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
		binding.bottomLayout.gravity = Gravity.BOTTOM
		binding.heroLayout.layoutParams = if(wide && !column)
			LinearLayout.LayoutParams(dp(330), wrap).apply { marginEnd = dp(24) }
		else if(wide)
			LinearLayout.LayoutParams(0, wrap, 1f).apply { marginEnd = dp(32) }
		else
			LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(22) }
		binding.actionsLayout.layoutParams = binding.actionsLayout.layoutParams.apply { width = if(column) dp(360) else match }
		// The row scrolls out to the edges of the screen
		val edge = if(column) 0 else dp(24)
		val startEdge = if(wide) 0 else edge
		binding.tilesScrollView.layoutParams = when
		{
			column -> LinearLayout.LayoutParams(dp(220), wrap)
			wide -> LinearLayout.LayoutParams(0, wrap, 1f)
			else -> LinearLayout.LayoutParams(match, wrap)
		}.apply {
			marginStart = -startEdge
			marginEnd = -edge
		}
		binding.tilesScrollView.setPadding(startEdge, 0, edge, 0)
		// Beside Play the row must not scroll over it
		binding.tilesScrollView.clipToPadding = wide && !column
		binding.tilesLayout.orientation = if(column) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
		binding.heroNameTextView.textSize = if(column) 68f else 48f
		scrolledTo = null
		layoutTiles()
	}

	private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()

	/** The chip the row was last scrolled to */
	private var scrolledTo: View? = null

	private fun layoutTiles()
	{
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

	/** On a narrow screen the picture ends behind the name; on a wide one it fills the screen. */
	private fun placePicture()
	{
		val top = binding.contentScrollView.top + binding.contentScrollView.paddingTop + binding.contentLayout.top +
			binding.bottomLayout.top + binding.heroLayout.top - binding.contentScrollView.scrollY
		binding.pictureView.textTop = top
		binding.pictureView.pictureBottom = if(wide) 0 else top + dp(56)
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
		binding.pictureView.setPicture(picture?.bitmap)
		binding.ambientView.isVisible = picture == null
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
		val quality = activity.getString((if(item.first is PsnDisplayHost) preferences.remoteResolution else preferences.resolution).title)
		binding.secondaryButton.text = quality
		binding.secondaryButton.contentDescription = activity.getString(R.string.home_quality, quality)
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
}
