// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.cloud

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.metallic.chiaki.common.KeystoreCipher
import com.metallic.chiaki.common.LogManager
import com.metallic.chiaki.common.PsnAccount
import com.metallic.chiaki.games.ConsoleGame
import com.metallic.chiaki.games.GameArt
import com.metallic.chiaki.games.StartOutcome
import com.metallic.chiaki.lib.CloudLibrary
import com.metallic.chiaki.trophies.GameTrophies
import com.metallic.chiaki.trophies.RecentGame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** PSN does not accept the stored sign-in any more */
class CloudSignInExpiredException: IOException("The cloud sign-in has expired")

/** PSN answers no more questions of this account for a while */
class PsnBusyException: IOException("PSN is limiting requests")

/**
 * The account whose trophies and played games the app shows, and that streams games from PlayStation's
 * cloud. Separate from PsnAccount, whose token only reaches the account's own consoles. This one keeps the NPSSO, which gives access to the whole PSN
 * account: it is stored encrypted with a Keystore key in noBackupFilesDir, and never logged.
 */
class CloudAccount private constructor(private val context: Context)
{
	companion object
	{
		private const val TAG = "CloudAccount"

		@SuppressLint("StaticFieldLeak") // the application context
		private var instance: CloudAccount? = null

		@Synchronized
		fun get(context: Context) = instance ?: CloudAccount(context.applicationContext).also { instance = it }

		private const val RECENT_GAMES = 20

		/** Whether this device can use the account at all */
		val isAvailable get() = CloudLibrary.isAvailable

		/**
		 * Whether the app offers cloud games. Off: since November 2026 PSN refuses to start PS5 games for clients
		 * other than its own devices (HTTP 401 when the game is authorized), so there would be nothing to play.
		 */
		const val OFFERED = false
	}

	private val cipher = KeystoreCipher("cloud_account")
	private val file = File(context.noBackupFilesDir, "cloud_account.bin")
	/** The last list of games, so the screen has something to show while the next one loads */
	private val gamesFile = File(context.noBackupFilesDir, "cloud_games.tsv")
	/** The games on the account's consoles, for the consoles screen before the next list is there */
	private val consoleGamesFile = File(context.noBackupFilesDir, "console_games.tsv")
	/** The lists chiaki-ng-core keeps */
	private val storageDir = File(context.noBackupFilesDir, "cloud")
	/** One call to PSN at a time */
	private val mutex = Mutex()
	/** Guards the files and epoch. Never held during a call to PSN, so signing out does not wait for one. */
	private val lock = Any()
	/** Counts sign-ins and sign-outs: a call that began before the last one must not store anything */
	private var epoch = 0

	val isSignedIn get() = file.exists()

	/** Keeps the sign-in of the PSN sign-in page */
	fun signIn(npsso: String) = synchronized(lock) {
		signOut()
		save(npsso, "")
	}

	fun signOut(): Unit = synchronized(lock) {
		epoch++
		if(isAvailable)
			CloudLibrary.close()
		file.delete()
		gamesFile.delete()
		consoleGamesFile.delete()
		storageDir.deleteRecursively()
	}

	private fun save(npsso: String, device: String)
	{
		val tmp = File(file.path + ".tmp")
		tmp.writeBytes(cipher.encrypt("$npsso\n$device".toByteArray()))
		if(!tmp.renameTo(file))
			throw IOException("Could not store the cloud sign-in")
	}

	/** Signs in again if this process has not yet. Throws CloudSignInExpiredException when that needs the sign-in page. */
	suspend fun open() = withContext(Dispatchers.IO) { mutex.withLock { openLocked() } }

	private fun openLocked()
	{
		if(!isSignedIn)
			throw CloudSignInExpiredException()
		if(CloudLibrary.isOpen)
			return
		val began = synchronized(lock) { epoch }
		val (npsso, device) = try
		{
			String(cipher.decrypt(file.readBytes())).split('\n').let { it[0] to it.getOrElse(1) { "" } }
		}
		catch(e: Exception)
		{
			// For example the Keystore key is gone
			Log.w(TAG, "Could not read the cloud sign-in", e)
			ifCurrent(began) { file.delete() }
			throw CloudSignInExpiredException()
		}
		val caFile = PsnAccount.get(context).ensureCaBundle()
		val result = logged({ it is CloudLibrary.OpenResult.Opened }) { log -> CloudLibrary.open(npsso, device, caFile, storageDir.absolutePath, log) }
		when(result)
		{
			is CloudLibrary.OpenResult.Opened ->
			{
				val current = ifCurrent(began) {
					if(result.device != device)
						save(npsso, result.device)
				}
				if(!current)
				{
					CloudLibrary.close()
					throw IOException("The cloud sign-in changed meanwhile")
				}
			}
			CloudLibrary.OpenResult.Refused ->
			{
				ifCurrent(began) { file.delete() }
				throw CloudSignInExpiredException()
			}
			CloudLibrary.OpenResult.Failed -> throw IOException("Could not reach PlayStation Network")
		}
	}

	/** The list of the last time, empty if there is none */
	suspend fun savedGames(): List<CloudGame> = withContext(Dispatchers.IO) {
		try { if(gamesFile.exists()) CloudGame.parse(gamesFile.readText()) else emptyList() }
		catch(e: IOException) { emptyList() }
	}

	/** Reads the games from PSN: a minute or more the first time, then chiaki-ng-core keeps most of it for a while. */
	suspend fun games(refresh: Boolean): List<CloudGame> = withContext(Dispatchers.IO) {
		mutex.withLock {
			val began = synchronized(lock) { epoch }
			openLocked()
			val lines = logged({ it != null }) { log -> CloudLibrary.games(refresh, log) }
				?: throw IOException("Could not read your games from PlayStation")
			ifCurrent(began) { gamesFile.writeText(lines) }
			CloudGame.parse(lines)
		}
	}

	/** The games the account played last on any console, the newest first */
	suspend fun recentGames(refresh: Boolean): List<RecentGame> =
		RecentGame.parse(ask { log -> CloudLibrary.recentGames(refresh, RECENT_GAMES, log) } ?: emptyList())

	/** The trophies of a game, or null if it has none */
	suspend fun trophies(titleId: String): GameTrophies? =
		ask { log -> CloudLibrary.trophies(titleId, log) }?.let { GameTrophies.parse(it) ?: throw IOException("PSN's trophies could not be read") }

	/** The games of the last time, empty if there are none */
	suspend fun savedConsoleGames(): List<ConsoleGame> = withContext(Dispatchers.IO) {
		try { if(isSignedIn && consoleGamesFile.exists()) ConsoleGame.parse(consoleGamesFile.readText().lines()) else emptyList() }
		catch(e: IOException) { emptyList() }
	}

	/** The games played lately on these PS5 consoles (MAC address as twelve hex digits, and name), the last one first for each */
	suspend fun consoleGames(consoles: List<Pair<String, String>>): List<ConsoleGame>
	{
		val began = synchronized(lock) { epoch }
		val text = consoles.joinToString("\n") { (mac, name) -> mac + "\t" + name.replace(Regex("[\t\n]"), " ") }
		val games = ConsoleGame.parse(ask { log -> CloudLibrary.consoleGames(text, RECENT_GAMES, log) } ?: emptyList())
		withContext(Dispatchers.IO) { ifCurrent(began) { consoleGamesFile.writeText(ConsoleGame.format(games)) } }
		return games
	}

	/** The store's art of a game, or null if there is none */
	suspend fun gameArt(conceptId: String): GameArt? =
		ask { log -> CloudLibrary.gameArt(conceptId, log) }?.firstOrNull()?.let { GameArt.parse(it) }

	/** Asks the console to start a game, up to ten seconds */
	suspend fun startGame(game: ConsoleGame, consoleName: String): StartOutcome
	{
		var outcome = StartOutcome.STARTED
		val lines = ask({ it == "late" || it == "refused" }) { log ->
			CloudLibrary.startGame(game.console, consoleName, game.titleId, log).also {
				if(it == "late") outcome = StartOutcome.LATE
				if(it == "refused") outcome = StartOutcome.REFUSED
			}
		}
		return if(lines == null) StartOutcome.NOT_THERE else outcome
	}

	/** The lines after "ok" or another word that is fine too, or null for "none" */
	private suspend fun ask(isFine: (String) -> Boolean = { false }, call: (String) -> String): List<String>? = withContext(Dispatchers.IO) {
		mutex.withLock {
			val began = synchronized(lock) { epoch }
			openLocked()
			val lines = logged({ it.startsWith("ok") || it == "none" || isFine(it) }, call).lines().filter { it.isNotEmpty() }
			val word = lines.firstOrNull()
			when
			{
				word == "ok" || word != null && isFine(word) -> lines.drop(1)
				word == "none" -> null
				word == "busy" -> throw PsnBusyException()
				word == "expired" ->
				{
					ifCurrent(began) {
						CloudLibrary.close()
						file.delete()
					}
					throw CloudSignInExpiredException()
				}
				else -> throw IOException("PSN did not answer")
			}
		}
	}

	/** Runs the change unless the account signed in or out since. Returns whether it ran. */
	private fun ifCurrent(began: Int, change: () -> Unit): Boolean = synchronized(lock) {
		if(epoch != began)
			return@synchronized false
		change()
		true
	}

	/** Runs a call with a log file, and keeps the log as a session log only if the call failed */
	private fun <T> logged(isGood: (T) -> Boolean, call: (String) -> T): T
	{
		val log = File(context.cacheDir, "cloud.log")
		val result = call(log.absolutePath)
		if(!isGood(result))
		{
			try { log.copyTo(LogManager(context).createNewFile().file, overwrite = true) }
			catch(e: IOException) { Log.w(TAG, "Could not keep the log", e) }
		}
		log.delete()
		return result
	}
}
