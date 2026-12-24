// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.stream

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.GLSurfaceView
import android.os.*
import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.graphics.Rect
import android.util.Rational
import androidx.annotation.RequiresApi
import android.view.*
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.metallic.chiaki.R
import com.metallic.chiaki.cloud.CloudAccount
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.common.PsnAccount
import com.metallic.chiaki.common.PsnSignIn
import android.util.Log
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import java.util.Locale
import kotlinx.coroutines.launch
import com.metallic.chiaki.common.ext.viewModelFactory
import com.metallic.chiaki.databinding.ActivityStreamBinding
import com.metallic.chiaki.games.ConsoleGame
import com.metallic.chiaki.games.GameLaunch
import com.metallic.chiaki.games.StartOutcome
import com.metallic.chiaki.games.StoreGamePictures
import com.metallic.chiaki.lib.Codec
import com.metallic.chiaki.lib.KeyboardEvent
import com.metallic.chiaki.lib.LedColorEvent
import com.metallic.chiaki.lib.PlayerIndexEvent
import com.metallic.chiaki.lib.ConnectInfo
import com.metallic.chiaki.lib.ControllerState
import com.metallic.chiaki.lib.ConnectVideoProfile
import com.metallic.chiaki.session.*
import com.metallic.chiaki.touchcontrols.DefaultTouchControlsFragment
import com.metallic.chiaki.touchcontrols.TouchControlsFragment
import com.metallic.chiaki.touchcontrols.TouchpadOnlyFragment
import com.metallic.chiaki.touchcontrols.ControlsEditorView
import com.metallic.chiaki.touchcontrols.ControlsLayout
import com.metallic.chiaki.regist.PsnLoginActivity
import com.metallic.chiaki.trophies.RecentGame
import com.metallic.chiaki.trophies.StreamTrophies
import android.widget.CompoundButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.metallic.chiaki.databinding.StreamOverlayCardsBinding
import com.metallic.chiaki.looks.AppStyle
import com.metallic.chiaki.looks.ConnectProgress
import com.metallic.chiaki.looks.LastPictures
import com.metallic.chiaki.looks.StreamMenuSheet
import com.metallic.chiaki.looks.TrophyPanel
import com.metallic.chiaki.looks.animationsEnabled
import com.metallic.chiaki.looks.ConnectScreen
import com.metallic.chiaki.looks.StreamLook
import com.metallic.chiaki.looks.applyAppStyle
import com.metallic.chiaki.looks.LookScreen
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlin.math.min

private sealed class DialogContents
private object StreamQuitDialog: DialogContents()
private object CreateErrorDialog: DialogContents()
private object PinRequestDialog: DialogContents()

/** The stream controls: the Classic overlay of activity_stream.xml, or the cards of the other looks */
private class OverlayViews(
	val root: View,
	val onScreenControlsSwitch: CompoundButton,
	val touchpadOnlySwitch: CompoundButton,
	val microphoneSwitch: CompoundButton,
	/** Classic and Status light; the sheet has its own */
	val displayModeToggle: MaterialButtonToggleGroup?,
	val arrangeButton: View? = null,
	/** Console home */
	val sheet: StreamMenuSheet? = null)
{
	val transformMode get() = sheet?.transformMode ?: TransformMode.fromButton(displayModeToggle?.checkedButtonId ?: View.NO_ID)
}

class StreamActivity : AppCompatActivity()
{
	companion object
	{
		const val EXTRA_CONNECT_INFO = "connect_info"
		/** Console name for the connecting screen, optional */
		const val EXTRA_CONSOLE_NAME = "console_name"
		/** ConsoleGame to start on the console */
		const val EXTRA_GAME = "game"
		/** LastPictures.keyOf the console, to show and keep the last picture of its stream */
		const val EXTRA_PICTURE_KEY = "picture_key"
		/** Debug builds only: show the stream screen as connected without a console, for UI tests */
		const val EXTRA_DEBUG_PRETEND_CONNECTED = "debug_pretend_connected"
		private const val HIDE_UI_TIMEOUT_MS = 2000L
		/** The stream menu closes by itself after this long without use */
		private const val MENU_TIMEOUT_MS = 10000L
		private const val STATS_INTERVAL_MS = 1000L
	}

	private lateinit var viewModel: StreamViewModel
	private lateinit var binding: ActivityStreamBinding
	private lateinit var insetsController: WindowInsetsControllerCompat
	private lateinit var overlay: OverlayViews
	private var appStyle = AppStyle.CLASSIC
	private var connectScreen: ConnectScreen? = null
	private lateinit var connectProgress: ConnectProgress

	private val uiVisibilityHandler = Handler(Looper.getMainLooper())

	override fun onCreate(savedInstanceState: Bundle?)
	{
		appStyle = applyAppStyle(LookScreen.STREAM)
		super.onCreate(savedInstanceState)

		val connectInfo = IntentCompat.getParcelableExtra(intent, EXTRA_CONNECT_INFO, ConnectInfo::class.java)
		if(connectInfo == null)
		{
			finish()
			return
		}

		viewModel = ViewModelProvider(this, viewModelFactory {
			StreamViewModel(application, connectInfo)
		})[StreamViewModel::class.java]

		viewModel.input.observe(this)
		lifecycle.addObserver(StreamVisibilityObserver(
			start = { startStreaming() },
			stop = { stopStreaming() }))

		binding = ActivityStreamBinding.inflate(layoutInflater)
		setContentView(binding.root)
		overlay = setupOverlay()
		connectProgress = ConnectProgress(this, connectInfo.isPsn, connectInfo.isCloud)
		connectScreen = ConnectScreen.create(appStyle, this, binding.connectContainer)?.also {
			binding.connectContainer.addView(it.root)
			binding.connectContainer.isVisible = true
			it.show(shownName, connectProgress)
		}
		setupPicture()
		setupGame()
		if(!appStyle.isClassic)
		{
			StreamLook.styleStats(appStyle, binding.filterStatsTextView)
			binding.liveEdgeView.style = appStyle
			// Their connecting screen replaces the Classic spinner and status text.
			binding.progressBar.isGone = true
			binding.statusTextView.isGone = true
		}

		WindowCompat.setDecorFitsSystemWindows(window, false)
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
			// Otherwise Android holds input back until the next screen refresh
			binding.root.requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_JOYSTICK or InputDevice.SOURCE_CLASS_POINTER)
		insetsController = WindowCompat.getInsetsController(window, window.decorView)
		insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

		ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { _, insets ->
			val systemBars = insets.isVisible(WindowInsetsCompat.Type.systemBars())
			if(systemBars)
				showOverlay()
			else if(!menuOpen)
				hideOverlay()
			insets
		}

		viewModel.onScreenControlsEnabled.observe(this, Observer {
			if(overlay.onScreenControlsSwitch.isChecked != it)
				overlay.onScreenControlsSwitch.isChecked = it
			if(overlay.onScreenControlsSwitch.isChecked)
				overlay.touchpadOnlySwitch.isChecked = false
		})
		overlay.onScreenControlsSwitch.setOnCheckedChangeListener { _, isChecked ->
			viewModel.setOnScreenControlsEnabled(isChecked)
			showOverlay()
		}

		viewModel.touchpadOnlyEnabled.observe(this, Observer {
			if(overlay.touchpadOnlySwitch.isChecked != it)
				overlay.touchpadOnlySwitch.isChecked = it
			if(overlay.touchpadOnlySwitch.isChecked)
				overlay.onScreenControlsSwitch.isChecked = false
		})
		overlay.touchpadOnlySwitch.setOnCheckedChangeListener { _, isChecked ->
			viewModel.setTouchpadOnlyEnabled(isChecked)
			showOverlay()
		}

		overlay.microphoneSwitch.setOnCheckedChangeListener { _, isChecked ->
			if(isChecked)
			{
				if(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
					enableMicrophone()
				else
					microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
			}
			else
				viewModel.session.setMicrophone(false)
			showOverlay()
		}

		overlay.displayModeToggle?.addOnButtonCheckedListener { _, _, _ ->
			adjustStreamViewAspect()
			showOverlay()
		}

		//viewModel.session.attachToTextureView(textureView)
		val videoProfile = connectInfo.videoProfile
		val filterSettings = Preferences(this).videoFilterSettings
		if(filterSettings.enabled && videoProfile.codec != Codec.CODEC_H265_HDR)
			attachFilterRenderer(filterSettings)
		else
			viewModel.session.attachToSurfaceView(binding.surfaceView)
		StreamFrameRate.request(if(filterRenderer != null) binding.filterSurfaceView else binding.surfaceView, videoProfile.maxFPS)
		viewModel.session.state.observe(this, Observer { this.stateChanged(it) })
		viewModel.session.keyboardEvent.observe(this, Observer { it?.let { keyboardEvent(it) } })
		onBackPressedDispatcher.addCallback(this) {
			when
			{
				controlsEditor != null -> controlsEditor?.cancel()
				menuOpen -> closeMenu()
				else -> leaveStream()
			}
		}
		setupMenuButton()
		autoReconnect = AutoReconnect(this, uiVisibilityHandler,
			isPlaying = { shownState == StreamStateConnected },
			reconnect = { attempt, max, networkChanged ->
				dialog?.dismiss()
				dialog = null
				viewModel.session.shutdown()
				resumeSession()
				viewModel.session.setStatus(getString(
					if(networkChanged) R.string.status_reconnecting_network else R.string.status_reconnecting, attempt, max))
			},
			waitForNetwork = {
				viewModel.session.shutdown()
				viewModel.session.setStatus(getString(R.string.status_waiting_network))
			},
			gaveUp = {
				MaterialAlertDialogBuilder(this)
					.setMessage(R.string.alert_message_no_network)
					.setPositiveButton(R.string.action_reconnect) { _, _ -> reconnect() }
					.setNegativeButton(R.string.action_quit_session) { _, _ -> finish() }
					.setOnCancelListener { finish() }
					.show()
			}).also { if(!connectInfo.isCloud) it.start() } // chiaki-ng-core reconnects to the same cloud server
		adjustStreamViewAspect()

		val feedback = ControllerFeedback(this) { viewModel.setControllerConnected(it != null) }
		viewModel.setControllerConnected(feedback.controller != null)
		viewModel.session.psnRetryStatus = getString(R.string.status_psn_retry)
		viewModel.session.status.observe(this, Observer { status ->
			binding.statusTextView.text = status ?: ""
			connectProgress.update(status)
			connectScreen?.show(shownName, connectProgress)
		})
		controllerFeedback = feedback
		if(Preferences(this).rumbleEnabled)
		{
			// Rumble on the controller's motors, or the phone's when the controller has none.
			viewModel.session.rumbleState.observe(this, Observer {
				feedback.rumble(it.left.toInt(), it.right.toInt())
			})
		}
		viewModel.session.lightState.observe(this, Observer {
			when(it)
			{
				is LedColorEvent -> feedback.setLightbar(it.red, it.green, it.blue)
				is PlayerIndexEvent -> feedback.setPlayerIndex(it.playerIndex)
				else -> {}
			}
		})
	}

	private var pictureKeeper: PictureKeeper? = null
	/** Taken during this stream, not yet given to the connecting screen */
	private var newPicture: Bitmap? = null

	/** The last picture of this console's stream: shown while connecting, and kept for the consoles screen */
	private fun setupPicture()
	{
		val key = intent.getStringExtra(EXTRA_PICTURE_KEY)
		if(key == null || appStyle != AppStyle.CONSOLE_HOME || !Preferences(this).keepLastPicture)
			return
		LastPictures.load(this, key) { picture ->
			// Of another game, maybe
			if(picture != null && !isDestroyed && game == null)
				connectScreen?.setPicture(picture.bitmap)
		}
		pictureKeeper = PictureKeeper(this, key,
			surfaceView = { if(filterRenderer != null) binding.filterSurfaceView else binding.surfaceView },
			// For a reconnect during the stream
			onPicture = { newPicture = it })
	}

	private var controllerFeedback: ControllerFeedback? = null

	private val consoleName get() = intent.getStringExtra(EXTRA_CONSOLE_NAME)
	private val game by lazy { IntentCompat.getParcelableExtra(intent, EXTRA_GAME, ConsoleGame::class.java) }
	private val shownName get() = game?.name ?: consoleName
	private var gameLaunch: GameLaunch? = null

	private fun setupGame()
	{
		val game = game ?: return
		if(!CloudAccount.isAvailable)
			return
		val account = CloudAccount.get(this)
		gameLaunch = GameLaunch(lifecycleScope,
			start = {
				try { account.startGame(game, consoleName ?: "") in listOf(StartOutcome.STARTED, StartOutcome.LATE) }
				catch(e: java.io.IOException)
				{
					Log.w("StreamActivity", "Could not start the game", e)
					false
				}
			},
			onFailed = { Toast.makeText(this, getString(R.string.game_not_started, consoleName ?: getString(R.string.console_unnamed), game.name), Toast.LENGTH_LONG).show() }
		).also { it.begin() }
		lifecycleScope.launch {
			StoreGamePictures(applicationContext, lifecycleScope, account).artwork(game)?.let { connectScreen?.setPicture(it.background) }
		}
	}

	private fun setupOverlay(): OverlayViews
	{
		if(appStyle.isClassic)
			return OverlayViews(binding.overlay, binding.onScreenControlsSwitch, binding.touchpadOnlySwitch,
				binding.microphoneSwitch, binding.displayModeToggle)
		val parent = binding.overlay.parent as ViewGroup
		val index = parent.indexOfChild(binding.overlay)
		parent.removeView(binding.overlay)
		if(appStyle == AppStyle.CONSOLE_HOME)
		{
			val sheet = StreamMenuSheet(this, parent)
			parent.addView(sheet.root, index)
			sheet.onClose = { closeMenu() }
			sheet.onTransformMode = { adjustStreamViewAspect() }
			sheet.onTopChanged = {
				menuTop = it
				movePictureAbove(it)
			}
			// Another picture mode, or the screen folded or turned
			binding.aspectRatioLayout.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
				if(top != oldTop || bottom != oldBottom)
					movePictureAbove(menuTop)
			}
			sheet.binding.leaveButton.setOnClickListener { leaveStream() }
			if(CloudAccount.isAvailable)
			{
				val panel = TrophyPanel(this, parent)
				parent.addView(panel.root, index + 1)
				panel.onClose = { closeMenu() }
				trophies = StreamTrophies(panel, CloudAccount.get(this), lifecycleScope, game?.let { RecentGame(it.titleId, it.name) }, isPartial = { PsnSignIn.state(this) == PsnSignIn.State.NO_TROPHIES }) {
					trophiesSignIn.launch(Intent(this, PsnLoginActivity::class.java))
				}
				sheet.onTrophies = { showTrophies() }
			}
			return OverlayViews(sheet.root, sheet.binding.touchButtonsTile, sheet.binding.touchpadTile,
				sheet.binding.microphoneTile, null, sheet.binding.arrangeButton, sheet)
		}
		// Same controls as cards in the band below the picture
		val cards = StreamOverlayCardsBinding.inflate(layoutInflater, parent, false)
		parent.addView(cards.root, index)
		cards.leaveButton.setOnClickListener { leaveStream() }
		return OverlayViews(cards.root, cards.onScreenControlsSwitch, cards.touchpadOnlySwitch,
			cards.microphoneSwitch, cards.displayModeToggle, cards.arrangeButton)
	}

	/** Console home, if this device can read them */
	private var trophies: StreamTrophies? = null
	/** Back from signing in for them: open them again once the stream runs */
	private var trophiesWanted = false
	private val trophiesSignIn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
		trophiesWanted = it.resultCode == RESULT_OK
	}

	/** In place of the menu, and closed like it */
	private fun showTrophies()
	{
		if(!menuOpen)
			openMenu()
		overlay.sheet?.hide()
		trophies?.open()
	}

	/** Top edge of the open menu sheet, null while it is closed */
	private var menuTop: Int? = null

	/** Moves the picture up out of the way of the open menu, as far as there is room above it */
	private fun movePictureAbove(menuTop: Int?)
	{
		val picture = binding.aspectRatioLayout
		val shift = if(menuTop == null) 0 else (picture.bottom - menuTop).coerceIn(0, picture.top.coerceAtLeast(0))
		if(animationsEnabled())
			picture.animate().translationY(-shift.toFloat()).setDuration(220).start()
		else
			picture.translationY = -shift.toFloat()
	}

	/** The connecting screen is up; it covers the touch controls */
	private var connectScreenShown = true

	private lateinit var autoReconnect: AutoReconnect
	private val lowLatencyWifi by lazy { LowLatencyWifi(this) }

	/** The stream menu was opened with the menu button and stays until closed */
	private var menuOpen = false
	private val closeMenuRunnable = Runnable { closeMenu() }
	private var controlsEditor: ControlsEditorView? = null

	private fun setupMenuButton()
	{
		val button = binding.menuButton
		button.setOnClickListener { if(menuOpen) closeMenu() else openMenu() }
		button.setOnLongClickListener { arrangeControls(); true }
		overlay.arrangeButton?.setOnClickListener { arrangeControls() }
		ControlsLayout.keepApplied(binding.mainStreamLayout) { mapOf("menu" to binding.menuButton) }
		// Stats move down a little so the menu button does not cover them.
		(binding.filterStatsTextView.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
			it.topMargin = (52 * resources.displayMetrics.density).toInt()
			binding.filterStatsTextView.layoutParams = it
		}
	}

	private fun openMenu()
	{
		menuOpen = true
		binding.menuButton.setImageResource(R.drawable.ic_stream_menu_close)
		binding.menuButton.contentDescription = getString(R.string.stream_menu_close)
		showOverlay()
	}

	private fun closeMenu()
	{
		menuOpen = false
		uiVisibilityHandler.removeCallbacks(closeMenuRunnable)
		binding.menuButton.setImageResource(R.drawable.ic_stream_menu)
		binding.menuButton.contentDescription = getString(R.string.stream_menu)
		hideOverlay()
		hideSystemUI()
	}

	/** Move and resize the on-screen controls and the menu button */
	private fun arrangeControls()
	{
		if(controlsEditor != null)
			return
		if(menuOpen)
			closeMenu()
		val fragment = supportFragmentManager.findFragmentById(R.id.controlsFragment) as? DefaultTouchControlsFragment ?: return
		val controlsView = fragment.view ?: return
		val key = ControlsLayout.key(this)
		val targets = fragment.movableViews() + ("menu" to binding.menuButton)
		// Show the controls while arranging, also when a controller or touchpad-only hides them.
		controlsView.isVisible = true
		val editor = ControlsEditorView(this, targets, ControlsLayout.load(this, key)) { placements ->
			if(placements != null)
				ControlsLayout.save(this, key, placements)
			binding.controlsEditorContainer.removeAllViews()
			binding.controlsEditorContainer.isGone = true
			controlsEditor = null
			controlsView.isVisible = viewModel.onScreenControlsVisible.value ?: true
		}
		binding.controlsEditorContainer.addView(editor, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
		binding.controlsEditorContainer.isVisible = true
		controlsEditor = editor
	}

	private fun showConnectScreen(show: Boolean)
	{
		val container = binding.connectContainer
		if(connectScreen == null || show == connectScreenShown)
			return
		connectScreenShown = show
		container.animate().cancel()
		if(show)
		{
			newPicture?.let { connectScreen?.setPicture(it) }
			newPicture = null
			container.alpha = 1f
			container.isVisible = true
		}
		else
		{
			container.animate().alpha(0f).setDuration(300).start()
			// Gone right after the fade in any case, so it never stays over the touch controls.
			container.postDelayed({ if(!connectScreenShown) container.isGone = true }, 320)
		}
	}

	private var filterRenderer: VideoFilterRenderer? = null

	private fun attachFilterRenderer(settings: VideoFilterSettings)
	{
		val videoProfile = viewModel.session.connectInfo.videoProfile
		val view = binding.filterSurfaceView
		binding.surfaceView.isGone = true
		view.isVisible = true
		view.setEGLContextClientVersion(3)
		view.preserveEGLContextOnPause = true
		// Render at the view size and scale in the shader. A fixed stream-size buffer relies on the
		// compositor to scale it, but EGL surfaces keep the "freeze" scaling mode on some devices
		// (seen on a Galaxy Z Fold7), which shows the buffer unscaled in a corner.
		val renderer = VideoFilterRenderer(view, videoProfile.width, videoProfile.height, settings,
			onSurfaceChanged = { surface, releaseOld ->
				uiVisibilityHandler.post {
					viewModel.session.setVideoSurface(surface)
					releaseOld()
				}
			},
			onStats = { stats ->
				uiVisibilityHandler.post { filterStats = stats }
			})
		view.setRenderer(renderer)
		view.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
		filterRenderer = renderer
	}

	private val controlsJobs = mutableMapOf<Int, Job>()
	private val touchStates = mutableMapOf<Int, ControllerState>()

	private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
		if(granted)
			enableMicrophone()
		else
		{
			overlay.microphoneSwitch.isChecked = false
			Toast.makeText(this, R.string.microphone_permission_denied, Toast.LENGTH_LONG).show()
		}
	}

	private fun enableMicrophone()
	{
		if(!viewModel.session.setMicrophone(true))
		{
			overlay.microphoneSwitch.isChecked = false
			Toast.makeText(this, R.string.microphone_failed, Toast.LENGTH_LONG).show()
		}
	}

	private val isCloud get() = viewModel.session.connectInfo.isCloud

	private fun leaveStream()
	{
		if(viewModel.session.state.value != StreamStateConnected)
		{
			finish()
			return
		}
		pictureKeeper?.take()
		if(isCloud)
		{
			MaterialAlertDialogBuilder(this)
				.setTitle(R.string.cloud_leave_title)
				.setMessage(R.string.cloud_leave_message)
				.setPositiveButton(R.string.cloud_leave) { _, _ -> finish() }
				.setNegativeButton(android.R.string.cancel) { _, _ -> }
				.show()
			return
		}
		when(Preferences(this).leaveAction)
		{
			Preferences.LeaveAction.REST -> restAndFinish()
			Preferences.LeaveAction.KEEP_ON -> finish()
			Preferences.LeaveAction.ASK -> MaterialAlertDialogBuilder(this)
				.setTitle(R.string.leave_stream_title)
				.setPositiveButton(R.string.action_leave_rest) { _, _ -> restAndFinish() }
				.setNegativeButton(R.string.action_leave_keep_on) { _, _ -> finish() }
				.setNeutralButton(android.R.string.cancel) { _, _ -> }
				.show()
		}
	}

	private fun restAndFinish()
	{
		// Not the console's own screens while it goes to rest
		pictureKeeper?.stop()
		viewModel.session.gotoBed()
		// Give the control message a moment to go out before the session stops.
		uiVisibilityHandler.postDelayed({ finish() }, 500)
	}

	private var keyboardDialog: androidx.appcompat.app.AlertDialog? = null

	private fun keyboardEvent(event: KeyboardEvent)
	{
		when(event.type)
		{
			KeyboardEvent.Type.OPEN ->
			{
				keyboardDialog?.dismiss()
				val editText = EditText(this).also {
					it.setText(event.text ?: "")
					it.setSelection(it.text.length)
					it.isSingleLine = true
				}
				keyboardDialog = MaterialAlertDialogBuilder(this)
					.setTitle(R.string.keyboard_dialog_title)
					.setView(editText)
					.setPositiveButton(android.R.string.ok) { _, _ ->
						viewModel.session.keyboardSetText(editText.text.toString())
						viewModel.session.keyboardAccept()
					}
					.setNegativeButton(android.R.string.cancel) { _, _ -> viewModel.session.keyboardReject() }
					.setOnCancelListener { viewModel.session.keyboardReject() }
					.show()
				editText.requestFocus()
			}
			KeyboardEvent.Type.REMOTE_CLOSE ->
			{
				keyboardDialog?.dismiss()
				keyboardDialog = null
			}
			KeyboardEvent.Type.TEXT_CHANGE -> {}
		}
	}

	private var filterStats: String? = null
	private val quality by lazy { StreamQuality(viewModel.session.connectInfo.videoProfile.maxFPS) }
	private var lastFramesRendered = -1L
	private var lastStatsTimeMs = 0L

	private val statsRunnable = object: Runnable
	{
		override fun run()
		{
			updateStreamStats()
			uiVisibilityHandler.postDelayed(this, STATS_INTERVAL_MS)
		}
	}

	private fun updateStreamStats()
	{
		val stats = viewModel.session.stats()
		val now = SystemClock.elapsedRealtime()
		val lines = mutableListOf<String>()
		if(stats != null)
		{
			val fps = if(lastFramesRendered >= 0 && now > lastStatsTimeMs)
				(stats.framesRendered - lastFramesRendered) * 1000.0 / (now - lastStatsTimeMs)
			else
				0.0
			// The first round has nothing to compare the frames with
			if(lastFramesRendered >= 0 && shownState == StreamStateConnected)
				quality.add(StreamQuality.Sample(fps, stats.packetLoss, stats.rttMs))
			overlay.sheet?.showQuality(quality)
			lastFramesRendered = stats.framesRendered
			lastStatsTimeMs = now
			val profile = viewModel.session.connectInfo.videoProfile
			if(!appStyle.isClassic)
			{
				binding.liveEdgeView.struggling = StreamLook.struggling(stats.packetLoss, fps, profile.maxFPS)
				binding.filterStatsTextView.text = StreamLook.formatStats(appStyle, profile.height, fps, stats.bitrateMbps,
					stats.packetLoss, stats.rttMs, viewModel.session.connectInfo.isPsn || isCloud,
					controllerFeedback?.takeIf { it.controller != null }?.description,
					filterStats, getString(if(isCloud) R.string.stream_stats_route_cloud else R.string.stream_stats_route_psn), getString(R.string.stream_stats_route_lan))
				return
			}
			lines += String.format("%dx%d · %.0f fps · %.1f Mbit/s · loss %.1f%% · RTT %.0f ms%s",
				profile.width, profile.height, fps, stats.bitrateMbps, stats.packetLoss * 100.0, stats.rttMs,
				if(isCloud) " · cloud" else if(viewModel.session.connectInfo.isPsn) " · PSN" else " · LAN")
			controllerFeedback?.let { lines += "Controller: ${it.description}" }
		}
		filterStats?.let { lines += it }
		binding.filterStatsTextView.text = lines.joinToString("\n")
	}

	/** Connects, with a fresh PSN token first for Remote Play over PSN (tokens expire after about an hour) */
	private fun resumeSession()
	{
		val session = viewModel.session
		connectProgress.reset()
		if(!session.connectInfo.isPsn)
		{
			session.setStatus(getString(if(isCloud) R.string.status_connecting_cloud else R.string.status_connecting_lan))
			session.resume()
			logInputSetup()
			return
		}
		session.setStatus(getString(R.string.status_connecting_psn))
		lifecycleScope.launch {
			try
			{
				val account = PsnAccount.get(this@StreamActivity)
				session.updatePsnToken(account.accessToken(), account.accessTokenExpiresAtMs)
			}
			catch(e: Exception)
			{
				Log.w("StreamActivity", "Could not refresh the PSN token, connecting with the old one", e)
			}
			if(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
			{
				session.resume()
				logInputSetup()
			}
		}
	}

	private val logRefreshRate = Runnable {
		val rate = binding.root.display?.refreshRate ?: return@Runnable
		viewModel.session.logInfo("Screen: %.1f Hz, asked for %s".format(Locale.ROOT, rate,
			StreamFrameRate.requested?.let { "%.1f Hz".format(Locale.ROOT, it) } ?: "nothing"))
	}

	/** Which input devices count as a controller, and so whether the touch controls show */
	private fun logInputSetup()
	{
		val session = viewModel.session
		val devices = controllerFeedback?.describeInputDevices().orEmpty()
		if(devices.isEmpty())
			session.logInfo("No controller-like input devices")
		devices.forEach { session.logInfo(it) }
		val preferences = Preferences(this)
		session.logInfo("Touch controls: setting ${if(viewModel.onScreenControlsEnabled.value == true) "on" else "off"}, " +
			"hide with a controller ${if(preferences.hideTouchWithController) "on" else "off"}, " +
			"touchpad only ${if(viewModel.touchpadOnlyEnabled.value == true) "on" else "off"}, " +
			"shown ${viewModel.onScreenControlsVisible.value == true}")
	}

	override fun onAttachFragment(fragment: Fragment)
	{
		super.onAttachFragment(fragment)
		if(fragment is TouchControlsFragment)
		{
			// Both touch fragments (on-screen controls and touchpad only) send their state. One job per
			// fragment: a single job slot let the second fragment cancel the first, so the on-screen
			// buttons never reached the console.
			val id = fragment.id
			controlsJobs[id]?.cancel()
			controlsJobs[id] = fragment.controllerState
				.onEach { state ->
					touchStates[id] = state
					viewModel.input.touchControllerState = touchStates.values.fold(ControllerState()) { all, one -> all or one }
				}
				.launchIn(lifecycleScope)
			fragment.onScreenControlsEnabled = viewModel.onScreenControlsVisible
			if(fragment is TouchpadOnlyFragment)
				fragment.touchpadOnlyEnabled = viewModel.touchpadOnlyEnabled
		}
	}

	private val pretendConnected get() =
		(applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
			intent.getBooleanExtra(EXTRA_DEBUG_PRETEND_CONNECTED, false)

	override fun onResume()
	{
		super.onResume()
		hideSystemUI()
	}

	/** Runs while the stream is visible (StreamVisibilityObserver), so a dialog over it only pauses the activity */
	private fun startStreaming()
	{
		lowLatencyWifi.acquire()
		filterRenderer?.let { binding.filterSurfaceView.onResume() }
		if(pretendConnected)
			// After the session's own (idle) state has been delivered on start
			binding.root.post { stateChanged(StreamStateConnected) }
		else
			resumeSession()
		val showStats = Preferences(this).videoFilterStats
		// The other looks also read the stats for the light along the picture's edge.
		if(showStats || !appStyle.isClassic)
		{
			binding.filterStatsTextView.isVisible = showStats
			lastFramesRendered = -1L
			uiVisibilityHandler.post(statsRunnable)
		}
	}

	private fun stopStreaming()
	{
		uiVisibilityHandler.removeCallbacks(logRefreshRate)
		lowLatencyWifi.release()
		pictureKeeper?.stop()
		uiVisibilityHandler.removeCallbacks(statsRunnable)
		autoReconnect.cancel()
		// The session ends when the stream is hidden, and with it the microphone.
		overlay.microphoneSwitch.isChecked = false
		viewModel.session.pause()
		filterRenderer?.let { binding.filterSurfaceView.onPause() }
		// Coming back would ask for a new server and start the game again: go back to the games instead.
		if(isCloud && !isChangingConfigurations)
			finish()
	}

	override fun onDestroy()
	{
		super.onDestroy()
		controlsJobs.values.forEach { it.cancel() }
		controlsJobs.clear()
		if(::autoReconnect.isInitialized)
			autoReconnect.stop()
		controllerFeedback?.close()
		controllerFeedback = null
		filterRenderer?.let {
			// The session lives in the view model and may outlive this activity.
			viewModel.session.setVideoSurface(null)
			it.release()
		}
		filterRenderer = null
	}

	private fun reconnect()
	{
		viewModel.session.shutdown()
		resumeSession()
	}

	private val hideSystemUIRunnable = Runnable { hideSystemUI() }

	private fun showOverlay()
	{
		overlay.sheet?.let {
			// Only from the menu button: a swipe for the system bars must not bring up the sheet
			if(menuOpen && trophies?.isOpen != true)
			{
				it.show()
				it.showQuality(quality)
				binding.filterStatsTextView.isVisible = false
			}
			uiVisibilityHandler.removeCallbacks(hideSystemUIRunnable)
			uiVisibilityHandler.postDelayed(hideSystemUIRunnable, HIDE_UI_TIMEOUT_MS)
			return
		}
		if(menuOpen)
		{
			uiVisibilityHandler.removeCallbacks(closeMenuRunnable)
			uiVisibilityHandler.postDelayed(closeMenuRunnable, MENU_TIMEOUT_MS)
		}
		overlay.root.isVisible = true
		overlay.root.animate()
			.alpha(1.0f)
			.setListener(object: AnimatorListenerAdapter()
			{
				override fun onAnimationEnd(animation: Animator)
				{
					overlay.root.alpha = 1.0f
				}
			})
		uiVisibilityHandler.removeCallbacks(hideSystemUIRunnable)
		uiVisibilityHandler.postDelayed(hideSystemUIRunnable, HIDE_UI_TIMEOUT_MS)
	}

	private fun hideOverlay()
	{
		overlay.sheet?.let {
			val hadTrophies = trophies?.close() ?: false
			if(it.hide() || hadTrophies)
				binding.filterStatsTextView.isVisible = Preferences(this).videoFilterStats
			return
		}
		overlay.root.animate()
			.alpha(0.0f)
			.setListener(object: AnimatorListenerAdapter()
			{
				override fun onAnimationEnd(animation: Animator)
				{
					overlay.root.isGone = true
				}
			})
	}

	override fun onConfigurationChanged(newConfig: android.content.res.Configuration)
	{
		// Fold/unfold or display change, handled in place so the stream keeps running.
		super.onConfigurationChanged(newConfig)
		hideSystemUI()
		adjustStreamViewAspect()
	}

	override fun onWindowFocusChanged(hasFocus: Boolean)
	{
		super.onWindowFocusChanged(hasFocus)
		if(hasFocus)
			hideSystemUI()
	}

	private fun hideSystemUI()
	{
		insetsController.hide(WindowInsetsCompat.Type.systemBars())
	}

	private var dialogContents: DialogContents? = null
	private var dialog: AlertDialog? = null
		set(value)
		{
			field = value
			if(value == null)
				dialogContents = null
		}

	// Picture-in-picture: keep playing in a small window when the user leaves the app

	private val pipSupported get() =
		Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

	private val pipWanted get() =
		pipSupported && Preferences(this).pictureInPicture && shownState == StreamStateConnected && controlsEditor == null

	@RequiresApi(Build.VERSION_CODES.O)
	private fun pipParams(): PictureInPictureParams
	{
		val profile = viewModel.session.connectInfo.videoProfile
		val builder = PictureInPictureParams.Builder()
			.setAspectRatio(Rational(profile.width, profile.height))
		val picture = Rect()
		if(binding.aspectRatioLayout.getGlobalVisibleRect(picture))
			builder.setSourceRectHint(picture)
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
		{
			// Android 12+: go into the window by itself with the home gesture, smoothly
			builder.setAutoEnterEnabled(pipWanted)
			builder.setSeamlessResizeEnabled(false)
		}
		return builder.build()
	}

	private fun updatePipParams()
	{
		if(pipSupported)
			try { setPictureInPictureParams(pipParams()) } catch(e: Exception) { Log.w("StreamActivity", "PiP params", e) }
	}

	override fun onUserLeaveHint()
	{
		super.onUserLeaveHint()
		// Before Android 12 there is no automatic entry
		if(Build.VERSION.SDK_INT < Build.VERSION_CODES.S && pipWanted)
			try { enterPictureInPictureMode(pipParams()) } catch(e: Exception) { Log.w("StreamActivity", "Could not enter PiP", e) }
	}

	/** Views hidden in the small window, with what they showed before */
	private val pipHidden = mutableMapOf<View, Int>()

	override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration)
	{
		super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
		if(isInPictureInPictureMode)
		{
			if(menuOpen)
				closeMenu()
			// Only the picture: no controls, menu, stats or overlay in the small window
			val views = listOfNotNull(
				supportFragmentManager.findFragmentById(R.id.controlsFragment)?.view,
				supportFragmentManager.findFragmentById(R.id.touchpadOnlyFragment)?.view,
				overlay.root, binding.menuButton, binding.filterStatsTextView, binding.liveEdgeView)
			for(view in views)
			{
				pipHidden[view] = view.visibility
				view.visibility = View.GONE
			}
			return
		}
		// Closed (the stream stops with onStop) rather than opened back up
		if(lifecycle.currentState == Lifecycle.State.CREATED)
		{
			finish()
			return
		}
		pipHidden.forEach { (view, visibility) -> view.visibility = visibility }
		pipHidden.clear()
		// The controls follow their settings, which may have changed meanwhile (a controller connected)
		supportFragmentManager.findFragmentById(R.id.controlsFragment)?.view?.isVisible = viewModel.onScreenControlsVisible.value ?: true
		supportFragmentManager.findFragmentById(R.id.touchpadOnlyFragment)?.view?.isVisible = viewModel.touchpadOnlyEnabled.value ?: false
		overlay.root.isGone = true
		hideSystemUI()
	}

	/** The last state shown, so playing means what the screen shows (also in the debug pretend mode) */
	private var shownState: StreamState = StreamStateIdle

	private fun stateChanged(state: StreamState)
	{
		shownState = state
		updatePipParams()
		binding.menuButton.isVisible = state == StreamStateConnected
		if(state == StreamStateConnected)
		{
			autoReconnect.onPlaying()
			gameLaunch?.connected()
			pictureKeeper?.start()
			// Android needs a moment to change the rate
			uiVisibilityHandler.removeCallbacks(logRefreshRate)
			uiVisibilityHandler.postDelayed(logRefreshRate, 3000)
			// After a reconnect the switch is still on, but the new session starts muted
			if(overlay.microphoneSwitch.isChecked)
				enableMicrophone()
			if(trophiesWanted)
			{
				trophiesWanted = false
				showTrophies()
			}
		}
		else
		{
			pictureKeeper?.stop()
			uiVisibilityHandler.removeCallbacks(logRefreshRate)
			quality.clear()
			if(menuOpen && overlay.sheet != null)
				closeMenu()
		}
		if(connectScreen != null)
		{
			showConnectScreen(state == StreamStateConnecting || state == StreamStateIdle || autoReconnect.active)
			binding.liveEdgeView.isVisible = state == StreamStateConnected
		}
		else
		{
			val connecting = state == StreamStateConnecting || autoReconnect.active
			binding.progressBar.visibility = if(connecting) View.VISIBLE else View.GONE
			binding.statusTextView.visibility = if(connecting) View.VISIBLE else View.GONE
		}

		when(state)
		{
			is StreamStateQuit ->
			{
				if(dialogContents != StreamQuitDialog)
				{
					if(state.reason.isError && !isCloud && autoReconnect.onQuit(state.reason))
					{
						// Reconnecting by itself: keep the connecting screen up, no error.
						showConnectScreen(true)
					}
					else if(state.reason.isError)
					{
						dialog?.dismiss()
						val reasonStr = state.reasonString
						val dialog = MaterialAlertDialogBuilder(this)
							.setMessage(if(isCloud && !reasonStr.isNullOrBlank()) reasonStr
								else getString(R.string.alert_message_session_quit, state.reason.toString())
									+ (if(reasonStr != null) "\n$reasonStr" else ""))
							.setPositiveButton(R.string.action_reconnect) { _, _ ->
								dialog = null
								reconnect()
							}
							.setOnCancelListener {
								dialog = null
								finish()
							}
							.setNegativeButton(R.string.action_quit_session) { _, _ ->
								dialog = null
								finish()
							}
							.create()
						dialogContents = StreamQuitDialog
						dialog.show()
					}
					else
						finish()
				}
			}

			is StreamStateCreateError ->
			{
				if(dialogContents != CreateErrorDialog)
				{
					dialog?.dismiss()
					val dialog = MaterialAlertDialogBuilder(this)
						.setMessage(getString(R.string.alert_message_session_create_error, state.error.errorCode.toString()))
						.setOnDismissListener {
							dialog = null
							finish()
						}
						.setNegativeButton(R.string.action_quit_session) { _, _ -> }
						.create()
					dialogContents = CreateErrorDialog
					dialog.show()
				}
			}

			is StreamStateLoginPinRequest ->
			{
				gameLaunch?.passcodeAsked()
				if(dialogContents != PinRequestDialog)
				{
					dialog?.dismiss()

					val view = layoutInflater.inflate(R.layout.dialog_login_pin, null)
					val pinEditText = view.findViewById<EditText>(R.id.pinEditText)

					val dialog = MaterialAlertDialogBuilder(this)
						.setMessage(
							if(state.pinIncorrect)
								R.string.alert_message_login_pin_request_incorrect
							else
								R.string.alert_message_login_pin_request)
						.setView(view)
						.setPositiveButton(R.string.action_login_pin_connect) { _, _ ->
							dialog = null
							viewModel.session.setLoginPin(pinEditText.text.toString())
						}
						.setOnCancelListener {
							dialog = null
							finish()
						}
						.setNegativeButton(R.string.action_quit_session) { _, _ ->
							dialog = null
							finish()
						}
						.create()
					dialogContents = PinRequestDialog
					dialog.show()
				}
			}
			else ->{}
		}
	}

	private fun adjustTextureViewAspect(textureView: TextureView)
	{
		val trans = TextureViewTransform(viewModel.session.connectInfo.videoProfile, textureView)
		val resolution = trans.resolutionFor(overlay.transformMode)
		Matrix().also {
			textureView.getTransform(it)
			it.setScale(resolution.width / trans.viewWidth, resolution.height / trans.viewHeight)
			it.postTranslate((trans.viewWidth - resolution.width) * 0.5f, (trans.viewHeight - resolution.height) * 0.5f)
			textureView.setTransform(it)
		}
	}

	private fun adjustSurfaceViewAspect()
	{
		val videoProfile = viewModel.session.connectInfo.videoProfile
		binding.aspectRatioLayout.aspectRatio = videoProfile.width.toFloat() / videoProfile.height.toFloat()
		binding.aspectRatioLayout.mode = overlay.transformMode
	}

	private fun adjustStreamViewAspect() = adjustSurfaceViewAspect()

	/** L1 + R1 + L3 + R3, like the desktop app: hold all four, the menu opens or closes when they are let go */
	private val menuChordKeys = setOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
		KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR)
	private val menuChordDown = mutableSetOf<Int>()
	private var menuChordComplete = false

	private fun menuChord(event: KeyEvent)
	{
		if(event.keyCode !in menuChordKeys || event.repeatCount > 0)
			return
		when(event.action)
		{
			KeyEvent.ACTION_DOWN ->
			{
				menuChordDown += event.keyCode
				if(menuChordDown.size == menuChordKeys.size)
					menuChordComplete = true
			}
			KeyEvent.ACTION_UP ->
			{
				menuChordDown -= event.keyCode
				if(menuChordComplete && shownState == StreamStateConnected && controlsEditor == null)
				{
					menuChordComplete = false
					if(menuOpen)
						closeMenu()
					else
					{
						openMenu()
						// Controller navigation: start on the first control of the menu
						overlay.onScreenControlsSwitch.post { overlay.onScreenControlsSwitch.requestFocusFromTouch() }
					}
				}
				else if(menuChordDown.isEmpty())
					menuChordComplete = false
			}
		}
	}

	override fun dispatchKeyEvent(event: KeyEvent): Boolean
	{
		menuChord(event)
		// While the menu is open the controller moves through it (A chooses, B closes). Releases
		// also go to the console, so no button stays held there; the menu needs them to complete a click.
		if(menuOpen && !event.isMenuChordKey())
		{
			if(event.action == KeyEvent.ACTION_UP)
				viewModel.input.dispatchKeyEvent(event)
			return super.dispatchKeyEvent(event)
		}
		return viewModel.input.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
	}

	private fun KeyEvent.isMenuChordKey() = keyCode in menuChordKeys

	override fun onGenericMotionEvent(event: MotionEvent): Boolean
	{
		// The D-pad of many controllers is an axis; with the menu open, let Android turn it into navigation.
		if(menuOpen)
			return super.onGenericMotionEvent(event)
		return viewModel.input.onGenericMotionEvent(event) || super.onGenericMotionEvent(event)
	}
}

enum class TransformMode
{
	FIT,
	STRETCH,
	ZOOM;

	companion object
	{
		fun fromButton(displayModeButtonId: Int)
			= when (displayModeButtonId)
			{
				R.id.display_mode_stretch_button -> STRETCH
				R.id.display_mode_zoom_button -> ZOOM
				else -> FIT
			}
	}
}

class TextureViewTransform(private val videoProfile: ConnectVideoProfile, private val textureView: TextureView)
{
	private val contentWidth : Float get() = videoProfile.width.toFloat()
	private val contentHeight : Float get() = videoProfile.height.toFloat()
	val viewWidth : Float get() = textureView.width.toFloat()
	val viewHeight : Float get() = textureView.height.toFloat()
	private val contentAspect : Float get() =  contentHeight / contentWidth

	fun resolutionFor(mode: TransformMode): Resolution
		= when(mode)
		{
			TransformMode.STRETCH -> strechedResolution
			TransformMode.ZOOM -> zoomedResolution
			TransformMode.FIT -> normalResolution
		}

	private val strechedResolution get() = Resolution(viewWidth, viewHeight)

	private val zoomedResolution get() =
		if(viewHeight > viewWidth * contentAspect)
		{
			val zoomFactor = viewHeight / contentHeight
			Resolution(contentWidth * zoomFactor, viewHeight)
		}
		else
		{
			val zoomFactor = viewWidth / contentWidth
			Resolution(viewWidth, contentHeight * zoomFactor)
		}

	private val normalResolution get() =
		if(viewHeight > viewWidth * contentAspect)
			Resolution(viewWidth, viewWidth * contentAspect)
		else
			Resolution(viewHeight / contentAspect, viewHeight)
}


data class Resolution(val width: Float, val height: Float)
