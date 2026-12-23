// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.session

import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.*
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.metallic.chiaki.common.LogManager
import com.metallic.chiaki.lib.*
import kotlin.concurrent.thread

sealed class StreamState
object StreamStateIdle: StreamState()
object StreamStateConnecting: StreamState()
object StreamStateConnected: StreamState()
data class StreamStateCreateError(val error: CreateError): StreamState()
data class StreamStateQuit(val reason: QuitReason, val reasonString: String?): StreamState()
data class StreamStateLoginPinRequest(val pinIncorrect: Boolean): StreamState()

private const val PSN_RETRY_DELAY_MS = 3000L

class StreamSession(
	connectInfo: ConnectInfo,
	val logManager: LogManager,
	val logVerbose: Boolean,
	val input: StreamInput,
	/** Called on a native thread when the console was registered over PSN */
	private val onRegistered: ((RegistHost) -> Unit)? = null)
{
	/** Changes from an auto-register connection to a stream connection once registered */
	var connectInfo = connectInfo
		private set
	private var registeredOverPsn = false
	/** One automatic retry when the console does not answer the PSN session start */
	private var psnRetried = false
	/** Text for the retry status, set by the activity */
	var psnRetryStatus: String = "Trying again…"
	companion object
	{
		private const val IN_USE_RETRY_DELAY_MS = 1500L
	}

	var session: Session? = null
		private set

	private val _state = MutableLiveData<StreamState>(StreamStateIdle)
	val state: LiveData<StreamState> get() = _state
	private val _keyboardEvent = MutableLiveData<KeyboardEvent?>(null)
	/** Console text field events, only with ConnectInfo.enableKeyboard */
	val keyboardEvent: LiveData<KeyboardEvent?> get() = _keyboardEvent
	private val _status = MutableLiveData<String?>(null)
	/** What the connection is doing right now, while connecting */
	val status: LiveData<String?> get() = _status
	fun setStatus(status: String) = _status.postValue(status)
	private val _lightState = MutableLiveData<Event?>(null)
	/** Latest LedColorEvent or PlayerIndexEvent */
	val lightState: LiveData<Event?> get() = _lightState
	private val _rumbleState = MutableLiveData<RumbleEvent>(RumbleEvent(0U, 0U))
	val rumbleState: LiveData<RumbleEvent> get() = _rumbleState

	private val inUseRetry = RemoteInUseRetry()
	private val mainHandler = Handler(Looper.getMainLooper())

	private var surfaceTexture: SurfaceTexture? = null
	private var surface: Surface? = null

	init
	{
		input.controllerStateChangedCallback = {
			session?.setControllerState(it)
		}
	}

	/** Remote Play over PSN: use a fresh access token for the next connection */
	fun updatePsnToken(token: String, expiresAtMs: Long)
	{
		if(connectInfo.isPsn)
			connectInfo = connectInfo.copy(psnToken = token, psnTokenExpiresAtMs = expiresAtMs)
	}

	/** Microphone on or off, false while not connected */
	fun setMicrophone(enabled: Boolean) = session?.setMicrophone(enabled) ?: false

	/** Adds a line to the session log, if a session is running */
	fun logInfo(message: String) { session?.logInfo(message) }

	/** Puts the console into rest mode, for leaving the stream */
	fun gotoBed() = session?.gotoBed()

	fun keyboardSetText(text: String) = session?.keyboardSetText(text)
	fun keyboardAccept() = session?.keyboardAccept()
	fun keyboardReject() = session?.keyboardReject()

	/** Live stream numbers, null while not connected */
	fun stats() = session?.stats()

	fun shutdown()
	{
		if(session != null)
			inUseRetry.sessionStopped()
		disposeSession()
		_state.value = StreamStateIdle
		//surfaceTexture?.release()
	}

	private fun disposeSession()
	{
		val session = session ?: return
		this.session = null
		if(!connectInfo.isCloud && !(connectInfo.isPsn && connectInfo.core != null))
		{
			session.stop()
			session.dispose()
			return
		}
		// Ending it takes requests over the internet, so do not wait for it here.
		session.eventCallback = null
		session.setSurface(null)
		session.stop()
		thread(name = "session closing") { session.dispose() }
	}

	fun pause()
	{
		// No retry or re-register reconnect after the user left the stream.
		mainHandler.removeCallbacksAndMessages(null)
		shutdown()
	}

	fun resume()
	{
		if(session != null)
			return
		try
		{
			val session = Session(connectInfo, logManager.createNewFile().file.absolutePath, logVerbose)
			_state.value = StreamStateConnecting
			session.eventCallback = { eventCallback(session, it) }
			session.start()
			val surface = surface
			if(surface != null)
				session.setSurface(surface)
			this.session = session
		}
		catch(e: CreateError)
		{
			_state.value = StreamStateCreateError(e)
		}
	}

	/** Runs on the main thread, unless the session was stopped or replaced meanwhile: its state is not ours any more. */
	private fun postIfCurrent(session: Session, block: () -> Unit)
	{
		mainHandler.post {
			if(this.session === session)
				block()
		}
	}

	private fun eventCallback(session: Session, event: Event)
	{
		when(event)
		{
			is ConnectedEvent ->
			{
				psnRetried = false
				postIfCurrent(session) { _state.value = StreamStateConnected }
			}
			is SessionRegistEvent ->
			{
				registeredOverPsn = true
				onRegistered?.invoke(event.host)
			}
			is QuitEvent ->
			{
				if(inUseRetry.shouldRetry(event.reason.value))
				{
					retryAfterInUse(session)
					return
				}
				if(connectInfo.isPsn && !psnRetried && event.reason.isError
					&& event.reasonString?.contains("starting the session on the console") == true)
				{
					// Often the console just ended the previous session and is not ready yet.
					psnRetried = true
					_status.postValue(psnRetryStatus)
					mainHandler.postDelayed({
						shutdown()
						resume()
					}, PSN_RETRY_DELAY_MS)
					return
				}
				if(connectInfo.autoRegist && registeredOverPsn && !event.reason.isError)
				{
					// Registered without a PIN, now connect again to stream.
					mainHandler.post {
						shutdown()
						connectInfo = connectInfo.copy(autoRegist = false)
						resume()
					}
					return
				}
				postIfCurrent(session) { _state.value = StreamStateQuit(event.reason, event.reasonString) }
			}
			is LoginPinRequestEvent -> postIfCurrent(session) {
				_state.value = StreamStateLoginPinRequest(event.pinIncorrect)
			}
			is RumbleEvent -> _rumbleState.postValue(event)
			is KeyboardEvent -> _keyboardEvent.postValue(event)
			is LedColorEvent, is PlayerIndexEvent -> _lightState.postValue(event)
			is StatusEvent -> postIfCurrent(session) { _status.value = event.status }
		}
	}

	/** For surfaces that are not owned by a view, such as the video filter renderer's */
	fun setVideoSurface(surface: Surface?)
	{
		this.surface = surface
		session?.setSurface(surface)
	}

	/** The console still holds our previous session, start again once it let go, still showing as connecting. */
	private fun retryAfterInUse(quitSession: Session)
	{
		mainHandler.postDelayed({
			// stopped or replaced meanwhile
			if(session === quitSession)
			{
				disposeSession()
				resume()
			}
		}, IN_USE_RETRY_DELAY_MS)
	}

	fun attachToSurfaceView(surfaceView: SurfaceView)
	{
		surfaceView.holder.addCallback(object: SurfaceHolder.Callback {
			override fun surfaceCreated(holder: SurfaceHolder) { }

			override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int)
			{
				val surface = holder.surface
				this@StreamSession.surface = surface
				session?.setSurface(surface)
			}

			override fun surfaceDestroyed(holder: SurfaceHolder)
			{
				this@StreamSession.surface = null
				session?.setSurface(null)
			}
		})
	}

	fun attachToTextureView(textureView: TextureView)
	{
		textureView.surfaceTextureListener = object: TextureView.SurfaceTextureListener {
			override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int)
			{
				if(surfaceTexture != null)
					return
				surfaceTexture = surface
				this@StreamSession.surface = Surface(surfaceTexture)
				session?.setSurface(Surface(surface))
			}

			override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean
			{
				// return false if we want to keep the surface texture
				return surfaceTexture == null
			}

			override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) { }
			override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
		}

		val surfaceTexture = surfaceTexture
		if(surfaceTexture != null)
			textureView.setSurfaceTexture(surfaceTexture)
	}

	fun setLoginPin(pin: String)
	{
		session?.setLoginPin(pin)
	}
}