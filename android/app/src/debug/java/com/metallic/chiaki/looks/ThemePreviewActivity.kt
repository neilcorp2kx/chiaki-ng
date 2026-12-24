// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import com.metallic.chiaki.R
import com.metallic.chiaki.common.DiscoveredDisplayHost
import com.metallic.chiaki.common.DisplayHost
import com.metallic.chiaki.common.MacAddress
import com.metallic.chiaki.common.ManualDisplayHost
import com.metallic.chiaki.common.ManualHost
import com.metallic.chiaki.common.PsnDisplayHost
import com.metallic.chiaki.common.RegisteredHost
import com.metallic.chiaki.common.ext.padForSystemBars
import com.metallic.chiaki.databinding.StreamOverlayCardsBinding
import com.metallic.chiaki.lib.DiscoveryHost
import com.metallic.chiaki.trophies.GameTrophies
import com.metallic.chiaki.trophies.RecentGame
import com.metallic.chiaki.trophies.Trophy
import com.metallic.chiaki.games.ConsoleGame
import com.metallic.chiaki.lib.PsnDevice
import com.metallic.chiaki.lib.Target
import android.util.Log
import androidx.lifecycle.lifecycleScope
import com.metallic.chiaki.common.getDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.Intent
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.lib.ConnectInfo
import com.metallic.chiaki.lib.CoreRegistration
import com.metallic.chiaki.stream.StreamActivity
import com.metallic.chiaki.stream.StreamQuality
import com.metallic.chiaki.settings.SettingsActivity
import com.metallic.chiaki.regist.RegistActivity
import com.metallic.chiaki.manualconsole.EditManualConsoleActivity

/**
 * Debug builds only: the looks' screens with sample consoles, for screenshots without a console.
 * Extras: look (status_light, console_home), screen (home [games [chosen, long]], empty, connect, stream, trophies [games, sign in, none], realstream, settings [category], regist, manual),
 * psn (connect over PSN, default true), step (freeze the connect screen at this status), controller,
 * picture (LastPictures key of the picture for connect and realstream).
 */
class ThemePreviewActivity: AppCompatActivity()
{
	private val handler = Handler(Looper.getMainLooper())
	private var home: HomeScreen? = null

	override fun onCreate(savedInstanceState: Bundle?)
	{
		val style = AppStyle.fromValue(intent.getStringExtra("look") ?: AppStyle.CONSOLE_HOME.value)
			.let { if(it.isClassic) AppStyle.CONSOLE_HOME else it }
		val screen = intent.getStringExtra("screen") ?: "home"
		if(screen == "cloudopen")
		{
			// Sign in to the cloud with a made-up token, which PSN refuses. The result goes to logcat.
			super.onCreate(savedInstanceState)
			val account = com.metallic.chiaki.cloud.CloudAccount.get(this)
			account.signIn("made-up-token")
			if(intent.getBooleanExtra("store_only", false))
			{
				finish()
				return
			}
			kotlin.concurrent.thread {
				val result = try { kotlinx.coroutines.runBlocking { account.open() }; "open" } catch(e: Exception) { e.toString() }
				Log.i("CloudOpen", "$result, signed in ${account.isSignedIn}")
			}
			finish()
			return
		}
		if(screen == "keystest")
		{
			super.onCreate(savedInstanceState)
			runKeysTest()
			return
		}
		if(screen == "settings" || screen == "regist" || screen == "manual")
		{
			// The real screens, in the look stored in the preferences
			super.onCreate(savedInstanceState)
			startActivity(when(screen)
			{
				"settings" -> Intent(this, SettingsActivity::class.java).also { i ->
					intent.getStringExtra("category")?.let { i.putExtra(SettingsActivity.EXTRA_CATEGORY, it) }
				}
				"regist" -> Intent(this, RegistActivity::class.java)
				else -> Intent(this, EditManualConsoleActivity::class.java)
			})
			finish()
			return
		}
		if(screen == "psnstream")
		{
			// chiaki-ng-core over PSN with a made-up token, which PSN refuses
			super.onCreate(savedInstanceState)
			val keys = ByteArray(0x10) { 0x31 }
			val info = ConnectInfo(true, "", keys, keys, Preferences(this).remoteVideoProfile, duid = "12".repeat(32), psnToken = "made-up-token",
				psnAccountId = ByteArray(8) { 1 }, hapticsRumblePercent = 100, core = CoreRegistration(Target.PS5_1, ByteArray(6) { 0x12 }, 2),
				psnTokenExpiresAtMs = System.currentTimeMillis() + 3600_000, caFile = com.metallic.chiaki.common.PsnAccount.get(this).ensureCaBundle())
			startActivity(Intent(this, StreamActivity::class.java)
				.putExtra(StreamActivity.EXTRA_CONNECT_INFO, info).putExtra(StreamActivity.EXTRA_CONSOLE_NAME, "Test console"))
			finish()
			return
		}
		if(screen == "realstream")
		{
			// The real stream screen, connecting to an unreachable test address (RFC 5737)
			super.onCreate(savedInstanceState)
			// or, with the extra core, chiaki-ng-core and optionally another host ("demo:<file>")
			val keys = ByteArray(0x10) { 0x31 }
			val info = ConnectInfo(true, intent.getStringExtra("host") ?: "192.0.2.1", keys, keys, Preferences(this).videoProfile,
				hapticsRumblePercent = 100,
				core = if(intent.getBooleanExtra("core", false)) CoreRegistration(Target.PS5_1, ByteArray(6) { 0x12 }, 2) else null)
			startActivity(Intent(this, StreamActivity::class.java)
				.putExtra(StreamActivity.EXTRA_CONNECT_INFO, info)
				.putExtra(StreamActivity.EXTRA_CONSOLE_NAME, "Test console")
				.putExtra(StreamActivity.EXTRA_GAME, sampleGames()[1].takeIf { intent.getBooleanExtra("game", false) })
				.putExtra(StreamActivity.EXTRA_PICTURE_KEY, intent.getStringExtra("picture"))
				.putExtra(StreamActivity.EXTRA_DEBUG_PRETEND_CONNECTED, intent.getBooleanExtra("pretend", false)))
			finish()
			return
		}
		val overStream = screen == "stream" || screen.startsWith("trophies")
		setTheme(if(screen == "connect" || overStream) style.streamTheme else style.mainTheme)
		super.onCreate(savedInstanceState)
		when
		{
			screen == "connect" -> showConnect(style)
			overStream -> showStream(style)
			else -> showHome(style, screen, if(screen == "empty") emptyList() else sampleHosts())
		}
	}

	private fun showHome(style: AppStyle, screen: String, hosts: List<DisplayHost>)
	{
		val toast = { text: String -> Toast.makeText(this, text, Toast.LENGTH_SHORT).show() }
		val home = HomeScreen.create(style, this, HomeActions(
			play = { toast("Play ${it.name}") },
			options = { host, _ -> toast("Options for ${host.name}") },
			addConsole = { toast("Add a console") },
			toggleDiscovery = { toast("Find on network") },
			openSettings = { toast("Settings") },
			openStreamSettings = { toast("Stream settings") },
			openCloud = if(screen.startsWith("home games")) null else ({}), registersOverPsn = { it.name == "Bedroom PS5" },
			playGame = { host, game, last -> toast("Start ${game.name} on ${host.name}, last ${last.name}") },
			pictures = SampleGamePictures(this), signIn = { toast("Sign in") }))
		this.home = home
		setContentView(home.root)
		home.contentView.padForSystemBars()
		if(screen.startsWith("home games"))
			home.setGames(mapOf("443322110000" to sampleGames()))
		home.setHosts(hosts)
		// The first game, or the one with the long name and without pictures
		val position = when(screen) { "home games chosen" -> 1; "home games long" -> 3; else -> 0 }
		if(position > 0)
			home.root.postDelayed({
				home.root.findViewById<RecyclerView>(R.id.gamesRecyclerView).findViewHolderForAdapterPosition(position)?.itemView?.performClick()
			}, 500)
		home.setDiscoveryActive(true)
		home.setPsnSignedIn(true)
		LastPictures.changes.observe(this) { home.refresh() }
		home.setControllerConnected(intent.getBooleanExtra("controller", false))
	}

	override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
		home?.onKeyDown(keyCode) == true || super.onKeyDown(keyCode, event)

	private fun showConnect(style: AppStyle)
	{
		val container = FrameLayout(this)
		val screen = ConnectScreen.create(style, this, container) ?: return
		container.addView(screen.root)
		setContentView(container)
		intent.getStringExtra("picture")?.let { key -> LastPictures.load(this, key) { screen.setPicture(it?.bitmap) } }
		val psn = intent.getBooleanExtra("psn", true)
		val progress = ConnectProgress(this, psn)
		val statuses = if(psn)
			listOf(
				getString(R.string.status_connecting_psn),
				"Checking the network…",
				"Creating a PSN session…",
				"Asking the console to start Remote Play through PSN…\nThis can take up to 30 seconds if it is in rest mode.",
				"Connecting to the console through PSN…",
				"Requesting a Remote Play session…",
				"Opening the data connection through PSN…",
				"Measuring the network…",
				"Waiting for the first picture…")
		else
			listOf(
				getString(R.string.status_connecting_lan),
				"Requesting a Remote Play session…",
				"The console accepted the connection…",
				"Measuring the network…",
				"Waiting for the first picture…")
		val name = if(psn) "PS5-962" else "Living room PS5"
		val step = intent.getIntExtra("step", -1)
		if(step >= 0)
		{
			statuses.take(step + 1).forEach { progress.update(it) }
			screen.show(name, progress)
			return
		}
		var i = 0
		val tick = object: Runnable
		{
			override fun run()
			{
				if(i == 0)
					progress.reset()
				progress.update(statuses[i])
				screen.show(name, progress)
				i = (i + 1) % statuses.size
				handler.postDelayed(this, 1800)
			}
		}
		handler.post(tick)
	}

	private fun showStream(style: AppStyle)
	{
		val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
		val picture = FrameLayout(this).apply {
			background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF2B4A6F.toInt(), 0xFF6A8CA8.toInt(), 0xFFC9B48A.toInt()))
		}
		val edge = LiveEdgeView(this).apply { this.style = style }
		picture.addView(edge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, (2 * resources.displayMetrics.density).toInt(), Gravity.TOP))
		root.addView(picture, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
		root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
			val w = v.width
			val h = (w * 9f / 16f).toInt().coerceAtMost(v.height)
			val lp = picture.layoutParams
			if(lp.width != w || lp.height != h)
				v.post { lp.width = w; lp.height = h; picture.layoutParams = lp }
		}
		val stats = TextView(this)
		root.addView(stats, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
		StreamLook.styleStats(style, stats)
		stats.text = StreamLook.formatStats(style, 1080, 60.0, 10.7, 0.0, 78.0, true, "GameSir-X5 Lite · 0 motor(s)", null,
			getString(R.string.stream_stats_route_psn), getString(R.string.stream_stats_route_lan))
		if(style == AppStyle.CONSOLE_HOME)
		{
			val sheet = StreamMenuSheet(this, root)
			root.addView(sheet.root)
			setContentView(root)
			stats.visibility = View.GONE
			sheet.binding.touchButtonsTile.isChecked = true
			sheet.onTopChanged = { top -> picture.translationY = -(picture.bottom - (top ?: picture.bottom)).coerceIn(0, picture.top.coerceAtLeast(0)).toFloat() }
			val quality = StreamQuality(60)
			repeat(60) { quality.add(StreamQuality.Sample(if(intent.getBooleanExtra("struggling", false)) 38.0 else 59.0,
				if(intent.getBooleanExtra("struggling", false)) 0.031 else 0.0, if(it == 24) 45.0 else 11.0 + it % 3)) }
			sheet.onTrophies = {}
			val screen = intent.getStringExtra("screen")
			if(screen?.startsWith("trophies") == true)
			{
				showTrophies(screen, root)
				return
			}
			sheet.show()
			sheet.showQuality(quality)
			return
		}
		val overlay = StreamOverlayCardsBinding.inflate(layoutInflater, root, false)
		root.addView(overlay.root)
		setContentView(root)
		edge.struggling = intent.getBooleanExtra("struggling", false)
		overlay.root.visibility = View.VISIBLE
	}

	/**
	 * Remote Play keys at rest: a console stored the old way (plain keys) is sealed by
	 * sealPlainKeys and still opens to the same keys; new consoles are stored sealed.
	 */
	private fun runKeysTest()
	{
		val text = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f; setPadding(48, 96, 48, 48) }
		setContentView(text)
		lifecycleScope.launch(Dispatchers.IO) {
			val result = try
			{
				val dao = getDatabase(this@ThemePreviewActivity).registeredHostDao()
				val mac = MacAddress(0x00ABCDEF0123L)
				dao.deleteByMac(mac)
				val plainRegist = ByteArray(16) { it.toByte() }
				val plainKey = ByteArray(16) { (it + 100).toByte() }
				val host = RegisteredHost(target = Target.PS5_1, apSsid = null, apBssid = null, apKey = null, apName = null,
					serverMac = mac, serverNickname = "Key test", rpRegistKey = plainRegist, rpKeyType = 0, rpKey = plainKey)
				dao.insertSealed(host) // as older versions stored it
				val legacy = dao.getByMacSealed(mac)!!
				dao.sealPlainKeys()
				val sealed = dao.getByMacSealed(mac)!!
				val opened = dao.getByMac(mac)!!
				val listed = dao.getAll().first().first { it.serverMac == mac }
				dao.deleteByMac(mac)
				dao.insert(host)
				val newSealed = dao.getByMacSealed(mac)!!
				val newOpened = dao.getByMac(mac)!!
				dao.deleteByMac(mac)
				val checks = listOf(
					"legacy row is plain" to (legacy.rpRegistKey.size == 16 && legacy.rpKey.size == 16),
					"upgrade sealed both keys" to (sealed.rpRegistKey.size > 16 && sealed.rpKey.size > 16 &&
						!sealed.rpRegistKey.contentEquals(plainRegist)),
					"sealed keys open to the same keys" to (opened.rpRegistKey.contentEquals(plainRegist) && opened.rpKey.contentEquals(plainKey)),
					"list gives plain keys" to (listed.rpRegistKey.contentEquals(plainRegist) && listed.rpKey.contentEquals(plainKey)),
					"new console stored sealed" to (newSealed.rpRegistKey.size > 16 && newSealed.rpKey.size > 16),
					"new console opens" to (newOpened.rpRegistKey.contentEquals(plainRegist) && newOpened.rpKey.contentEquals(plainKey)))
				checks.joinToString("\n") { (name, ok) -> "${if(ok) "PASS" else "FAIL"} $name" } +
					"\nKEYS TEST ${if(checks.all { it.second }) "PASSED" else "FAILED"}"
			}
			catch(e: Exception)
			{
				"KEYS TEST FAILED: $e"
			}
			Log.i("KeysTest", result.replace("\n", " | "))
			withContext(Dispatchers.Main) { text.text = result }
		}
	}

	override fun onDestroy()
	{
		super.onDestroy()
		handler.removeCallbacksAndMessages(null)
	}

	private fun sampleGames() = listOf("Lanternfall", "Harbour Lights", "The Long Way Round: Definitive Edition", "Copper & Salt", "Nine Winters", "Paper Rally")
		.mapIndexed { i, name -> ConsoleGame("443322110000", "PPSA0000${i}_00", name, "sample", "$i", System.currentTimeMillis() - (i * 30 + 2) * 3600_000L) }

	private fun showTrophies(screen: String, root: ViewGroup)
	{
		val panel = TrophyPanel(this, root)
		root.addView(panel.root)
		val games = listOf("Lanternfall", "The Long Way Round: Definitive Edition", "Harbour Lights", "Copper & Salt", "Nine Winters", "Paper Rally")
			.mapIndexed { i, name -> RecentGame("PPSA0000${i}_00", name) }
		fun trophy(id: Int, grade: Trophy.Grade, name: String, detail: String, count: Long? = null, target: Long? = null, rate: Double? = null,
			hidden: Boolean = false, earned: Boolean = false) = Trophy(id, grade, earned, if(earned) id * 1000L else null, hidden, count, target, rate, name, detail)
		val trophies = GameTrophies("Lanternfall", 31, 44, listOf(
			trophy(0, Trophy.Grade.PLATINUM, "Lamplighter", "Earn every other trophy", rate = 0.6),
			trophy(1, Trophy.Grade.BRONZE, "Keeper of the shore", "Light every lamp by the lake", 18, 20, 31.0),
			trophy(2, Trophy.Grade.SILVER, "Old roads", "Find the forgotten paths", 9, 12, 18.4),
			trophy(3, Trophy.Grade.GOLD, "Last light", "Finish the story on Hard", rate = 4.2),
			trophy(4, Trophy.Grade.BRONZE, "The door below", "Open the door under the mill", rate = 22.0, hidden = true),
			trophy(5, Trophy.Grade.BRONZE, "First spark", "Light your first lamp", rate = 97.1, earned = true),
			trophy(6, Trophy.Grade.SILVER, "Ten thousand steps and then some", "Walk all the way around the lake without using a boat or a lift", rate = 41.0, earned = true)))
		panel.onChooseGame = { panel.showGames(games, games[0]) }
		panel.onBackToTrophies = { panel.showTrophies(trophies, true) }
		panel.onGame = { panel.showNoTrophies(it, true) }
		panel.show()
		when(screen)
		{
			"trophies games" -> panel.showGames(games, games[0])
			"trophies sign in" -> panel.showMessage(R.string.trophies_sign_in_body, R.string.action_psn_sign_in)
			"trophies none" -> panel.showNoTrophies(games[1], true)
			else -> panel.showTrophies(trophies, true)
		}
	}

	private fun registered(name: String, mac: Long) = RegisteredHost(
		target = Target.PS5_1, apSsid = null, apBssid = null, apKey = null, apName = null,
		serverMac = MacAddress(mac), serverNickname = name,
		rpRegistKey = ByteArray(0x10), rpKeyType = 0, rpKey = ByteArray(0x10))

	private fun discovered(state: DiscoveryHost.State, addr: String, name: String, id: String, app: String? = null) = DiscoveryHost(
		state = state, hostRequestPort = 997.toUShort(), hostAddr = addr, systemVersion = "09000000",
		deviceDiscoveryProtocolVersion = "00030010", hostName = name, hostType = "PS5", hostId = id,
		runningAppTitleid = app?.let { "PPSA01325" }, runningAppName = app)

	private fun sampleHosts(): List<DisplayHost> = listOf(
		PsnDisplayHost(registered("PS5-962", 0x0011223344L), PsnDevice("PS5-962", "0000000700410080", true, true, true)),
		DiscoveredDisplayHost(registered("Living room PS5", 0x0055667788L), discovered(DiscoveryHost.State.STANDBY, "192.168.0.89", "Living room PS5", "AABBCCDDEEFF")),
		DiscoveredDisplayHost(null, discovered(DiscoveryHost.State.READY, "192.168.0.120", "Bedroom PS5", "112233445566", "Astro Bot")),
		ManualDisplayHost(null, ManualHost(id = 1, host = "ps5.example.net", registeredHost = null)))
}
