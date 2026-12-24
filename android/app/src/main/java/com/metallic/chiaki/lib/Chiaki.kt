package com.metallic.chiaki.lib

import android.os.Parcelable
import android.util.Log
import android.view.Surface
import kotlinx.parcelize.Parcelize
import java.util.UUID
import java.lang.Exception
import java.net.InetSocketAddress
import kotlin.math.abs

enum class Target(val value: Int)
{
	PS4_UNKNOWN(0),
	PS4_8(800),
	PS4_9(900),
	PS4_10(1000),
	PS5_UNKNOWN(1000000),
	PS5_1(1000100);

	companion object
	{
		@JvmStatic
		fun fromValue(value: Int) = values().firstOrNull { it.value == value } ?: PS4_10
	}

	val isPS5 get() = value >= PS5_UNKNOWN.value
}

enum class VideoResolutionPreset(val value: Int)
{
	RES_360P(1),
	RES_540P(2),
	RES_720P(3),
	RES_1080P(4)
}

enum class VideoFPSPreset(val value: Int)
{
	FPS_30(30),
	FPS_60(60)
}

enum class Codec(val value: Int)
{
	CODEC_H264(0),
	CODEC_H265(1),
	CODEC_H265_HDR(2)
}

@Parcelize
data class ConnectVideoProfile(
	val width: Int,
	val height: Int,
	val maxFPS: Int,
	val bitrate: Int,
	val codec: Codec
): Parcelable
{
	companion object
	{
		fun preset(resolutionPreset: VideoResolutionPreset, fpsPreset: VideoFPSPreset, codec: Codec)
				= ChiakiNative.videoProfilePreset(resolutionPreset.value, fpsPreset.value, codec)
	}
}

@Parcelize
data class ConnectInfo(
	val ps5: Boolean,
	val host: String,
	val registKey: ByteArray,
	val morning: ByteArray,
	val videoProfile: ConnectVideoProfile,
	/** Remote Play over PSN: console duid (64 hex chars) from psnListDevices(). Null connects to host directly. */
	val duid: String? = null,
	/** PSN access token, required with duid */
	val psnToken: String? = null,
	/** 8 byte PSN account id, required with duid */
	val psnAccountId: ByteArray? = null,
	/** With duid: register the console over PSN (no PIN), send SessionRegistEvent and stop */
	val autoRegist: Boolean = false,
	/** Experimental: the console sends its text fields to the client keyboard (KeyboardEvent) */
	val enableKeyboard: Boolean = false,
	/** > 0: connect as a DualSense client and turn haptics into RumbleEvents at this strength (100 = desktop "Normal") */
	val hapticsRumblePercent: Int = 0,
	/** Stream with chiaki-ng-core instead of the classic library. Not with autoRegist. */
	val core: CoreRegistration? = null,
	/** For core with duid: when psnToken expires, and the file with the certificates to trust */
	val psnTokenExpiresAtMs: Long = 0,
	val caFile: String? = null,
	/** Stream this game (its PlayStation Store product id) from the cloud, without a console. host and the keys are not used. */
	val cloudProductId: String? = null
): Parcelable
{
	val isPsn get() = duid != null
	val isCloud get() = cloudProductId != null

	companion object
	{
		fun cloud(productId: String, videoProfile: ConnectVideoProfile, hapticsRumblePercent: Int) =
			ConnectInfo(true, "", ByteArray(0), ByteArray(0), videoProfile, hapticsRumblePercent = hapticsRumblePercent, cloudProductId = productId)
	}
}

/** What chiaki-ng-core needs to know about a registered console, besides the keys in ConnectInfo */
@Parcelize
data class CoreRegistration(val target: Target, val mac: ByteArray, val rpKeyType: Int): Parcelable

/** A console listed for the signed-in PSN account */
data class PsnDevice(
	val name: String,
	val duid: String,
	val ps5: Boolean,
	val remotePlayEnabled: Boolean,
	/** PSN can wake it from rest mode (wakeupEnabledPowerModes has networkStandby) */
	val networkWakeupEnabled: Boolean
)

/** Diagnostic: TLS connection to host like the PSN websocket, incl. chain recovery. Blocks. */
fun psnTlsSelfTest(host: String) = ChiakiNative.psnTlsSelfTest(host)

/** CA bundle (PEM) for the HTTPS requests of Remote Play over PSN */
fun setPsnCaInfo(path: String?) = ChiakiNative.setCaInfo(path)

/** Lists the PS5 consoles of the PSN account. Blocks on the network, returns null on failure (details in logcat). */
fun psnListDevices(accessToken: String, logFile: String?): List<PsnDevice>? =
	ChiakiNative.psnListDevices(accessToken, logFile)?.filterNotNull()

private class ChiakiNative
{
	data class CreateResult(var errorCode: Int, var ptr: Long)
	companion object
	{
		init
		{
			System.loadLibrary("chiaki-jni")
		}
		@JvmStatic external fun errorCodeToString(value: Int): String
		@JvmStatic external fun quitReasonToString(value: Int): String
		@JvmStatic external fun quitReasonIsError(value: Int): Boolean
		@JvmStatic external fun videoProfilePreset(resolutionPreset: Int, fpsPreset: Int, codec: Codec): ConnectVideoProfile
		@JvmStatic external fun sessionCreate(result: CreateResult, connectInfo: ConnectInfo, logFile: String?, logVerbose: Boolean, javaSession: Session)
		@JvmStatic external fun sessionFree(ptr: Long)
		@JvmStatic external fun sessionStart(ptr: Long): Int
		@JvmStatic external fun sessionStop(ptr: Long): Int
		@JvmStatic external fun sessionJoin(ptr: Long): Int
		@JvmStatic external fun sessionSetSurface(ptr: Long, surface: Surface?)
		@JvmStatic external fun sessionSetControllerState(ptr: Long, controllerState: ControllerState)
		@JvmStatic external fun sessionSetLoginPin(ptr: Long, pin: String)
		@JvmStatic external fun discoveryServiceCreate(result: CreateResult, options: DiscoveryServiceOptions, javaService: DiscoveryService)
		@JvmStatic external fun discoveryServiceFree(ptr: Long)
		@JvmStatic external fun discoveryServiceWakeup(ptr: Long, host: String, userCredential: Long, ps5: Boolean)
		@JvmStatic external fun registStart(result: CreateResult, registInfo: RegistInfo, javaLog: ChiakiLog, javaRegist: Regist)
		@JvmStatic external fun registStop(ptr: Long)
		@JvmStatic external fun registFree(ptr: Long)
		@JvmStatic external fun setCaInfo(path: String?)
		@JvmStatic external fun sessionGetStats(ptr: Long): DoubleArray
		@JvmStatic external fun sessionGotoBed(ptr: Long): Int
		@JvmStatic external fun sessionLogInfo(ptr: Long, message: String)
		@JvmStatic external fun sessionSetMicrophone(ptr: Long, enabled: Boolean): Boolean
		@JvmStatic external fun sessionKeyboardSetText(ptr: Long, text: String): Int
		@JvmStatic external fun sessionKeyboardAccept(ptr: Long): Int
		@JvmStatic external fun sessionKeyboardReject(ptr: Long): Int
		@JvmStatic external fun psnTlsSelfTest(host: String): Boolean
		@JvmStatic external fun psnListDevices(token: String, logFile: String?): Array<PsnDevice?>?
	}
}

/** Home streaming on chiaki-ng-core, see android/core. Only built for some ABIs. */
internal class CoreNative
{
	companion object
	{
		val isAvailable by lazy {
			try
			{
				System.loadLibrary("chiaki-core-jni")
				true
			}
			catch(e: UnsatisfiedLinkError)
			{
				Log.w("Chiaki", "chiaki-core-jni is not available", e)
				false
			}
		}
		@JvmStatic external fun create(session: Session, logFile: String?, logVerbose: Boolean, host: String, mac: ByteArray,
			target: Int, rpKeyType: Int, registKey: ByteArray, rpKey: ByteArray,
			height: Int, fps: Int, bitrate: Int, codec: Int, hapticsRumblePercent: Int): Long
		@JvmStatic external fun free(ptr: Long)
		@JvmStatic external fun start(ptr: Long): Boolean
		@JvmStatic external fun stop(ptr: Long, rest: Boolean)
		@JvmStatic external fun join(ptr: Long)
		@JvmStatic external fun setSurface(ptr: Long, surface: Surface?)
		@JvmStatic external fun setController(ptr: Long, ints: IntArray, motion: FloatArray)
		@JvmStatic external fun setLoginPin(ptr: Long, pin: String)
		@JvmStatic external fun setMicrophone(ptr: Long, enabled: Boolean): Boolean
		@JvmStatic external fun stats(ptr: Long): DoubleArray
		@JvmStatic external fun logInfo(message: String)
		@JvmStatic external fun createPsn(session: Session, logFile: String?, logVerbose: Boolean, token: String, tokenExpiresAtMs: Long,
			accountId: ByteArray, duid: String, caFile: String, mac: ByteArray, target: Int, rpKeyType: Int, registKey: ByteArray, rpKey: ByteArray,
			height: Int, fps: Int, bitrate: Int, codec: Int, hapticsRumblePercent: Int): Long
		@JvmStatic external fun createCloud(session: Session, logFile: String?, logVerbose: Boolean, productId: String,
			height: Int, fps: Int, bitrate: Int, codec: Int, hapticsRumblePercent: Int): Long
		@JvmStatic external fun cloudOpen(npsso: String, device: String, correlationId: String, caFile: String, storageDir: String, logFile: String): ByteArray
		@JvmStatic external fun cloudIsOpen(): Boolean
		@JvmStatic external fun cloudClose()
		@JvmStatic external fun cloudGames(refresh: Boolean, logFile: String): ByteArray?
		@JvmStatic external fun cloudGamesProgress(): IntArray
		@JvmStatic external fun recentGames(refresh: Boolean, most: Int, logFile: String): ByteArray
		@JvmStatic external fun trophies(titleId: String, logFile: String): ByteArray
		@JvmStatic external fun consoleGames(consoles: String, most: Int, logFile: String): ByteArray
		@JvmStatic external fun gameArt(conceptId: String, logFile: String): ByteArray
		@JvmStatic external fun startGame(mac: String, name: String, titleId: String, logFile: String): ByteArray
	}
}

/** Whether ConnectInfo.core can be used on this device */
val isCoreEngineAvailable get() = CoreNative.isAvailable

/** The PSN account chiaki-ng-core streams from the cloud with. One at a time, used through CloudAccount. */
object CloudLibrary
{
	sealed class OpenResult
	{
		/** device: identifies this phone to PSN, to pass again the next time */
		data class Opened(val device: String): OpenResult()
		/** PSN wants a new sign-in */
		object Refused: OpenResult()
		object Failed: OpenResult()
	}

	/** What games() is doing: the core's catalog::FetchStep, and its pages (expected is null when unknown) */
	class Progress(val step: Int, val pages: Int, val expected: Int?)

	val isAvailable get() = CoreNative.isAvailable
	val isOpen get() = CoreNative.isAvailable && CoreNative.cloudIsOpen()

	/** Blocks for the network. device is empty the first time. */
	fun open(npsso: String, device: String, caFile: String, storageDir: String, logFile: String): OpenResult
	{
		check(CoreNative.isAvailable) // loads the library
		return when(val result = CoreNative.cloudOpen(npsso, device, UUID.randomUUID().toString(), caFile, storageDir, logFile).toString(Charsets.UTF_8))
		{
			"refused" -> OpenResult.Refused
			"failed" -> OpenResult.Failed
			else -> OpenResult.Opened(result)
		}
	}

	fun close() = CoreNative.cloudClose()

	/** Blocks for the network, see CloudGame.parse for the lines. Null on failure. */
	fun games(refresh: Boolean, logFile: String) = CoreNative.cloudGames(refresh, logFile)?.toString(Charsets.UTF_8)

	/** Blocks for the network. The first line says how it went, see trophies.cpp. */
	fun recentGames(refresh: Boolean, most: Int, logFile: String) = CoreNative.recentGames(refresh, most, logFile).toString(Charsets.UTF_8)
	/** Blocks for the network. The first line says how it went, see trophies.cpp. */
	fun trophies(titleId: String, logFile: String) = CoreNative.trophies(titleId, logFile).toString(Charsets.UTF_8)

	/** Blocks for the network. The first line says how it went, see games.cpp. */
	fun consoleGames(consoles: String, most: Int, logFile: String) = CoreNative.consoleGames(consoles, most, logFile).toString(Charsets.UTF_8)
	/** Blocks for the network. The first line says how it went, see games.cpp. */
	fun gameArt(conceptId: String, logFile: String) = CoreNative.gameArt(conceptId, logFile).toString(Charsets.UTF_8)
	/** Blocks for the network, up to ten seconds. The line says how it went, see games.cpp. */
	fun startGame(mac: String, name: String, titleId: String, logFile: String) = CoreNative.startGame(mac, name, titleId, logFile).toString(Charsets.UTF_8)

	val progress get() = CoreNative.cloudGamesProgress().let { Progress(it[0], it[1], it[2].takeIf { n -> n >= 0 }) }
}

class ErrorCode(val value: Int)
{
	companion object
	{
		internal val SUCCESS get() = ErrorCode(0)
		internal val UNKNOWN get() = ErrorCode(1) // CHIAKI_ERR_UNKNOWN
	}

	override fun toString() = ChiakiNative.errorCodeToString(value)
	var isSuccess = value == 0
}

class ChiakiLog(val levelMask: Int, val callback: (level: Int, text: String) -> Unit)
{
	companion object
	{
		fun formatLog(level: Int, text: String) =
			"[${when(level)
				{
					Level.DEBUG.value -> "D"
					Level.VERBOSE.value -> "V"
					Level.INFO.value -> "I"
					Level.WARNING.value -> "W"
					Level.ERROR.value -> "E"
					else -> "?"
				}
			}] $text"
	}

	enum class Level(val value: Int)
	{
		DEBUG(1 shl 4),
		VERBOSE(1 shl 3),
		INFO(1 shl 2),
		WARNING(1 shl 1),
		ERROR(1 shl 0),
		ALL(0.inv())
	}

	private fun log(level: Int, text: String)
	{
		callback(level, text)
	}

	fun d(text: String) = log(Level.DEBUG.value, text)
	fun v(text: String) = log(Level.VERBOSE.value, text)
	fun i(text: String) = log(Level.INFO.value, text)
	fun w(text: String) = log(Level.WARNING.value, text)
	fun e(text: String) = log(Level.ERROR.value, text)
}

private fun maxAbs(a: Short, b: Short) = if(abs(a.toInt()) > abs(b.toInt())) a else b

private val CONTROLLER_TOUCHES_MAX = 2 // must be the same as CHIAKI_CONTROLLER_TOUCHES_MAX

data class ControllerTouch(
	var x: UShort = 0U,
	var y: UShort = 0U,
	var id: Byte = -1 // -1 = up
)

data class ControllerState constructor(
	var buttons: UInt = 0U,
	var l2State: UByte = 0U,
	var r2State: UByte = 0U,
	var leftX: Short = 0,
	var leftY: Short = 0,
	var rightX: Short = 0,
	var rightY: Short = 0,
	private var touchIdNext: UByte = 0U,
	var touches: Array<ControllerTouch> = arrayOf(ControllerTouch(), ControllerTouch()),
	var gyroX: Float = 0.0f,
	var gyroY: Float = 0.0f,
	var gyroZ: Float = 0.0f,
	var accelX: Float = 0.0f,
	var accelY: Float = 1.0f,
	var accelZ: Float = 0.0f,
	var orientX: Float = 0.0f,
	var orientY: Float = 0.0f,
	var orientZ: Float = 0.0f,
	var orientW: Float = 1.0f
){
	init
	{
		// Own the touches, so copy() and or() give states that later touch changes cannot alter
		// (equals compares them by content). From upstream PR #824.
		touches = touches.map { it.copy() }.toTypedArray()
	}

	companion object
	{
		val BUTTON_CROSS 		= (1 shl 0).toUInt()
		val BUTTON_MOON 		= (1 shl 1).toUInt()
		val BUTTON_BOX 			= (1 shl 2).toUInt()
		val BUTTON_PYRAMID 		= (1 shl 3).toUInt()
		val BUTTON_DPAD_LEFT 	= (1 shl 4).toUInt()
		val BUTTON_DPAD_RIGHT	= (1 shl 5).toUInt()
		val BUTTON_DPAD_UP 		= (1 shl 6).toUInt()
		val BUTTON_DPAD_DOWN 	= (1 shl 7).toUInt()
		val BUTTON_L1 			= (1 shl 8).toUInt()
		val BUTTON_R1 			= (1 shl 9).toUInt()
		val BUTTON_L3			= (1 shl 10).toUInt()
		val BUTTON_R3			= (1 shl 11).toUInt()
		val BUTTON_OPTIONS		= (1 shl 12).toUInt()
		val BUTTON_SHARE 		= (1 shl 13).toUInt()
		val BUTTON_TOUCHPAD		= (1 shl 14).toUInt()
		val BUTTON_PS			= (1 shl 15).toUInt()
		val TOUCHPAD_WIDTH: UShort = 1920U
		val TOUCHPAD_HEIGHT: UShort = 942U
	}

	infix fun or(o: ControllerState) = ControllerState(
		buttons = buttons or o.buttons,
		l2State = maxOf(l2State, o.l2State),
		r2State = maxOf(r2State, o.r2State),
		leftX = maxAbs(leftX, o.leftX),
		leftY = maxAbs(leftY, o.leftY),
		rightX = maxAbs(rightX, o.rightX),
		rightY = maxAbs(rightY, o.rightY),
		touches = touches.zip(o.touches) { a, b -> if(a.id >= 0) a else b }.toTypedArray(),
		gyroX = gyroX,
		gyroY = gyroY,
		gyroZ = gyroZ,
		accelX = accelX,
		accelY = accelY,
		accelZ = accelZ,
		orientX = orientX,
		orientY = orientY,
		orientZ = orientZ,
		orientW = orientW
	)

	override fun equals(other: Any?): Boolean
	{
		if(this === other) return true
		if(javaClass != other?.javaClass) return false

		other as ControllerState

		if(buttons != other.buttons) return false
		if(l2State != other.l2State) return false
		if(r2State != other.r2State) return false
		if(leftX != other.leftX) return false
		if(leftY != other.leftY) return false
		if(rightX != other.rightX) return false
		if(rightY != other.rightY) return false
		if(touchIdNext != other.touchIdNext) return false
		if(!touches.contentEquals(other.touches)) return false
		if(gyroX != other.gyroX) return false
		if(gyroY != other.gyroY) return false
		if(gyroZ != other.gyroZ) return false
		if(accelX != other.accelX) return false
		if(accelY != other.accelY) return false
		if(accelZ != other.accelZ) return false
		if(orientX != other.orientX) return false
		if(orientY != other.orientY) return false
		if(orientZ != other.orientZ) return false
		if(orientW != other.orientW) return false

		return true
	}

	override fun hashCode(): Int
	{
		var result = buttons.hashCode()
		result = 31 * result + l2State.hashCode()
		result = 31 * result + r2State.hashCode()
		result = 31 * result + leftX
		result = 31 * result + leftY
		result = 31 * result + rightX
		result = 31 * result + rightY
		result = 31 * result + touchIdNext.hashCode()
		result = 31 * result + touches.contentHashCode()
		result = 31 * result + gyroX.hashCode()
		result = 31 * result + gyroY.hashCode()
		result = 31 * result + gyroZ.hashCode()
		result = 31 * result + accelX.hashCode()
		result = 31 * result + accelY.hashCode()
		result = 31 * result + accelZ.hashCode()
		result = 31 * result + orientX.hashCode()
		result = 31 * result + orientY.hashCode()
		result = 31 * result + orientZ.hashCode()
		result = 31 * result + orientW.hashCode()
		return result
	}

	fun startTouch(x: UShort, y: UShort): UByte? =
		touches
			.find { it.id < 0 }
			?.also {
				it.id = touchIdNext.toByte()
				it.x = x
				it.y = y
				touchIdNext = ((touchIdNext + 1U) and 0x7fU).toUByte()
			}?.id?.toUByte()

	fun stopTouch(id: UByte)
	{
		touches.find {
			it.id >= 0 && it.id == id.toByte()
		}?.let {
			it.id = -1
		}
	}

	fun setTouchPos(id: UByte, x: UShort, y: UShort): Boolean
		= touches.find {
			it.id >= 0 && it.id == id.toByte()
		}?.let {
			val r = it.x != x || it.y != y
			it.x = x
			it.y = y
			r
		} ?: false
}

class QuitReason(val value: Int)
{
	companion object
	{
		const val SESSION_REQUEST_RP_IN_USE = 4 // CHIAKI_QUIT_REASON_SESSION_REQUEST_RP_IN_USE
	}

	override fun toString() = ChiakiNative.quitReasonToString(value)

	val isError = ChiakiNative.quitReasonIsError(value)
}

sealed class Event
object ConnectedEvent: Event()
data class LoginPinRequestEvent(val pinIncorrect: Boolean): Event()
data class QuitEvent(val reason: QuitReason, val reasonString: String?): Event()
data class RumbleEvent(val left: UByte, val right: UByte): Event()
/** The console opened (OPEN), changed (TEXT_CHANGE) or closed (REMOTE_CLOSE) a text field */
data class KeyboardEvent(val type: Type, val text: String?): Event()
{
	enum class Type { OPEN, TEXT_CHANGE, REMOTE_CLOSE }
}
/** Human-readable connection step, e.g. "Requesting a Remote Play session…" */
data class StatusEvent(val status: String): Event()
/** Lightbar color requested by the console (DualSense clients) */
data class LedColorEvent(val red: Int, val green: Int, val blue: Int): Event()
/** Player number requested by the console (DualSense clients) */
data class PlayerIndexEvent(val playerIndex: Int): Event()
/** The console was registered over PSN (ConnectInfo.autoRegist) */
data class SessionRegistEvent(val host: RegistHost): Event()

class CreateError(val errorCode: ErrorCode): Exception("Failed to create a native object: $errorCode")

class Session(connectInfo: ConnectInfo, logFile: String?, logVerbose: Boolean)
{
	interface EventCallback
	{
		fun sessionEvent(event: Event)
	}

	private var nativePtr: Long
	/** Which library nativePtr belongs to */
	private val isCore = connectInfo.isCloud || connectInfo.core != null && !connectInfo.autoRegist && CoreNative.isAvailable
	var eventCallback: ((event: Event) -> Unit)? = null

	init
	{
		if(connectInfo.cloudProductId != null)
		{
			val profile = connectInfo.videoProfile
			nativePtr = if(!CoreNative.isAvailable) 0L else CoreNative.createCloud(this, logFile, logVerbose, connectInfo.cloudProductId,
				profile.height, profile.maxFPS, profile.bitrate, profile.codec.value, connectInfo.hapticsRumblePercent)
			if(nativePtr == 0L)
				throw CreateError(ErrorCode.UNKNOWN)
		}
		else if(isCore)
		{
			val core = connectInfo.core!!
			val profile = connectInfo.videoProfile
			nativePtr = if(connectInfo.duid != null)
				CoreNative.createPsn(this, logFile, logVerbose, connectInfo.psnToken ?: "", connectInfo.psnTokenExpiresAtMs,
					connectInfo.psnAccountId ?: ByteArray(0), connectInfo.duid, connectInfo.caFile ?: "", core.mac, core.target.value, core.rpKeyType,
					connectInfo.registKey, connectInfo.morning, profile.height, profile.maxFPS, profile.bitrate, profile.codec.value,
					connectInfo.hapticsRumblePercent)
			else
				CoreNative.create(this, logFile, logVerbose, connectInfo.host, core.mac, core.target.value, core.rpKeyType,
					connectInfo.registKey, connectInfo.morning, profile.height, profile.maxFPS, profile.bitrate, profile.codec.value,
					connectInfo.hapticsRumblePercent)
			if(nativePtr == 0L)
				throw CreateError(ErrorCode.UNKNOWN)
		}
		else
		{
			val result = ChiakiNative.CreateResult(0, 0)
			ChiakiNative.sessionCreate(result, connectInfo, logFile, logVerbose, this)
			val errorCode = ErrorCode(result.errorCode)
			if(!errorCode.isSuccess)
				throw CreateError(errorCode)
			nativePtr = result.ptr
		}
	}

	fun start(): ErrorCode
	{
		if(!isCore)
			return ErrorCode(ChiakiNative.sessionStart(nativePtr))
		if(!CoreNative.start(nativePtr))
		{
			// There is no quit event for this
			dispose()
			throw CreateError(ErrorCode.UNKNOWN)
		}
		return ErrorCode.SUCCESS
	}

	fun stop(): ErrorCode
	{
		if(!isCore)
			return ErrorCode(ChiakiNative.sessionStop(nativePtr))
		CoreNative.stop(nativePtr, false)
		return ErrorCode.SUCCESS
	}

	fun dispose()
	{
		if(nativePtr == 0L)
			return
		if(isCore)
		{
			CoreNative.join(nativePtr)
			CoreNative.free(nativePtr)
		}
		else
		{
			ChiakiNative.sessionJoin(nativePtr)
			ChiakiNative.sessionFree(nativePtr)
		}
		nativePtr = 0L
	}

	private fun event(event: Event)
	{
		eventCallback?.let { it(event) }
	}

	private fun eventConnected()
	{
		event(ConnectedEvent)
	}

	private fun eventLoginPinRequest(pinIncorrect: Boolean)
	{
		event(LoginPinRequestEvent(pinIncorrect))
	}

	private fun eventQuit(reasonValue: Int, reasonString: String?)
	{
		event(QuitEvent(QuitReason(reasonValue), reasonString))
	}

	private fun eventRumble(left: Int, right: Int)
	{
		event(RumbleEvent(left.toUByte(), right.toUByte()))
	}

	private fun eventRegist(host: RegistHost)
	{
		event(SessionRegistEvent(host))
	}

	private fun eventStatus(status: String)
	{
		event(StatusEvent(status))
	}

	private fun eventLedColor(red: Int, green: Int, blue: Int)
	{
		event(LedColorEvent(red, green, blue))
	}

	private fun eventPlayerIndex(playerIndex: Int)
	{
		event(PlayerIndexEvent(playerIndex))
	}

	/** text is UTF-8 from the console; malformed parts are replaced */
	private fun eventKeyboard(type: Int, text: ByteArray?)
	{
		event(KeyboardEvent(KeyboardEvent.Type.values()[type], text?.toString(Charsets.UTF_8)))
	}

	/** Unmutes (capture + send) or mutes the microphone. Needs RECORD_AUDIO. Returns false if capture failed. */
	fun setMicrophone(enabled: Boolean) = if(isCore) CoreNative.setMicrophone(nativePtr, enabled) else ChiakiNative.sessionSetMicrophone(nativePtr, enabled)

	/** Puts the console into rest mode */
	fun gotoBed(): ErrorCode
	{
		if(!isCore)
			return ErrorCode(ChiakiNative.sessionGotoBed(nativePtr))
		CoreNative.stop(nativePtr, true)
		return ErrorCode.SUCCESS
	}
	/** Adds a line to the session log */
	fun logInfo(message: String) = if(isCore) CoreNative.logInfo(message) else ChiakiNative.sessionLogInfo(nativePtr, message)
	fun keyboardSetText(text: String) = if(isCore) ErrorCode.UNKNOWN else ErrorCode(ChiakiNative.sessionKeyboardSetText(nativePtr, text))
	fun keyboardAccept() = if(isCore) ErrorCode.UNKNOWN else ErrorCode(ChiakiNative.sessionKeyboardAccept(nativePtr))
	fun keyboardReject() = if(isCore) ErrorCode.UNKNOWN else ErrorCode(ChiakiNative.sessionKeyboardReject(nativePtr))

	/** Live numbers from the stream, read from any thread */
	data class Stats(val bitrateMbps: Double, val packetLoss: Double, val rttMs: Double, val framesRendered: Long)

	fun stats(): Stats?
	{
		val ptr = nativePtr
		if(ptr == 0L)
			return null
		val s = if(isCore) CoreNative.stats(ptr) else ChiakiNative.sessionGetStats(ptr)
		return Stats(s[0], s[1], s[2], s[3].toLong())
	}

	fun setSurface(surface: Surface?)
	{
		if(isCore)
			CoreNative.setSurface(nativePtr, surface)
		else
			ChiakiNative.sessionSetSurface(nativePtr, surface)
	}

	fun setControllerState(controllerState: ControllerState)
	{
		if(!isCore)
		{
			ChiakiNative.sessionSetControllerState(nativePtr, controllerState)
			return
		}
		val s = controllerState
		val (t0, t1) = s.touches
		CoreNative.setController(nativePtr,
			intArrayOf(s.buttons.toInt(), s.l2State.toInt(), s.r2State.toInt(),
				s.leftX.toInt(), s.leftY.toInt(), s.rightX.toInt(), s.rightY.toInt(),
				t0.id.toInt(), t0.x.toInt(), t0.y.toInt(), t1.id.toInt(), t1.x.toInt(), t1.y.toInt()),
			floatArrayOf(s.gyroX, s.gyroY, s.gyroZ, s.accelX, s.accelY, s.accelZ, s.orientX, s.orientY, s.orientZ, s.orientW))
	}

	fun setLoginPin(pin: String)
	{
		if(isCore)
			CoreNative.setLoginPin(nativePtr, pin)
		else
			ChiakiNative.sessionSetLoginPin(nativePtr, pin)
	}
}

data class DiscoveryHost(
	val state: State,
	val hostRequestPort: UShort,
	val hostAddr: String?,
	val systemVersion: String?,
	val deviceDiscoveryProtocolVersion: String?,
	val hostName: String?,
	val hostType: String?,
	val hostId: String?,
	val runningAppTitleid: String?,
	val runningAppName: String?)
{
	enum class State
	{
		UNKNOWN,
		READY,
		STANDBY
	}
	
	val isPS5 get() = deviceDiscoveryProtocolVersion == "00030010"
}


data class DiscoveryServiceOptions(
	val hostsMax: ULong,
	val hostDropPings: ULong,
	val pingMs: ULong,
	val sendAddr: InetSocketAddress
)

class DiscoveryService(
	options: DiscoveryServiceOptions,
	val callback: ((hosts: List<DiscoveryHost>) -> Unit)?)
{
	companion object
	{
		fun wakeup(service: DiscoveryService?, host: String, userCredential: ULong, ps5: Boolean) =
			ChiakiNative.discoveryServiceWakeup(service?.nativePtr ?: 0, host, userCredential.toLong(), ps5)
	}

	private var nativePtr: Long

	init
	{
		val result = ChiakiNative.CreateResult(0, 0)
		ChiakiNative.discoveryServiceCreate(result, options, this)
		val errorCode = ErrorCode(result.errorCode)
		if(!errorCode.isSuccess)
			throw CreateError(errorCode)
		nativePtr = result.ptr
	}

	fun dispose()
	{
		if(nativePtr == 0L)
			return
		ChiakiNative.discoveryServiceFree(nativePtr)
		nativePtr = 0L
	}

	private fun hostsUpdated(hosts: Array<DiscoveryHost>)
	{
		val hostsList = hosts.toList()
		Log.i("Chiaki", "got hosts from native: $hostsList")
		callback?.let { it(hostsList) }
	}

}

@Parcelize
data class RegistInfo(
	val target: Target,
	val host: String,
	val broadcast: Boolean,
	val psnOnlineId: String?,
	val psnAccountId: ByteArray?,
	val pin: Int
): Parcelable
{
	companion object
	{
		const val ACCOUNT_ID_SIZE = 8
	}
}

data class RegistHost(
	val target: Target,
	val apSsid: String,
	val apBssid: String,
	val apKey: String,
	val apName: String,
	val serverMac: ByteArray,
	val serverNickname: String,
	val rpRegistKey: ByteArray,
	val rpKeyType: UInt,
	val rpKey: ByteArray
)

sealed class RegistEvent
object RegistEventCanceled: RegistEvent()
object RegistEventFailed: RegistEvent()
class RegistEventSuccess(val host: RegistHost): RegistEvent()

class Regist(
	info: RegistInfo,
	log: ChiakiLog,
	val callback: (RegistEvent) -> Unit
)
{
	private var nativePtr: Long

	init
	{
		val result = ChiakiNative.CreateResult(0, 0)
		ChiakiNative.registStart(result, info, log, this)
		val errorCode = ErrorCode(result.errorCode)
		if(!errorCode.isSuccess)
			throw CreateError(errorCode)
		nativePtr = result.ptr
	}

	fun stop()
	{
		ChiakiNative.registStop(nativePtr)
	}

	fun dispose()
	{
		if(nativePtr == 0L)
			return
		ChiakiNative.registFree(nativePtr)
		nativePtr = 0L
	}

	private fun event(event: RegistEvent)
	{
		callback(event)
	}
}
