// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.cloud

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.metallic.chiaki.common.KeystoreCipher
import com.metallic.chiaki.common.LogManager
import com.metallic.chiaki.common.PsnAccount
import com.metallic.chiaki.lib.CloudLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** PSN does not accept the stored sign-in any more */
class CloudSignInExpiredException: IOException("The cloud sign-in has expired")

/**
 * The account that streams games from PlayStation's cloud. Separate from PsnAccount, whose token only
 * reaches the account's own consoles. This one keeps the NPSSO, which gives access to the whole PSN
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

		/** Whether this device can stream from the cloud at all */
		val isAvailable get() = CloudLibrary.isAvailable
	}

	private val cipher = KeystoreCipher("cloud_account")
	private val file = File(context.noBackupFilesDir, "cloud_account.bin")
	/** The last list of games, so the screen has something to show while the next one loads */
	private val gamesFile = File(context.noBackupFilesDir, "cloud_games.tsv")
	/** The lists chiaki-ng-core keeps */
	private val storageDir = File(context.noBackupFilesDir, "cloud")
	private val mutex = Mutex()

	val isSignedIn get() = file.exists()

	/** Keeps the sign-in of the PSN sign-in page */
	fun signIn(npsso: String)
	{
		signOut()
		save(npsso, "")
	}

	fun signOut()
	{
		if(isAvailable)
			CloudLibrary.close()
		file.delete()
		gamesFile.delete()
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
		val (npsso, device) = try
		{
			String(cipher.decrypt(file.readBytes())).split('\n').let { it[0] to it.getOrElse(1) { "" } }
		}
		catch(e: Exception)
		{
			// For example the Keystore key is gone
			Log.w(TAG, "Could not read the cloud sign-in", e)
			file.delete()
			throw CloudSignInExpiredException()
		}
		val caFile = PsnAccount.get(context).ensureCaBundle()
		val result = logged({ it is CloudLibrary.OpenResult.Opened }) { log -> CloudLibrary.open(npsso, device, caFile, storageDir.absolutePath, log) }
		when(result)
		{
			is CloudLibrary.OpenResult.Opened -> if(result.device != device) save(npsso, result.device)
			CloudLibrary.OpenResult.Refused ->
			{
				file.delete()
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
			openLocked()
			val lines = logged({ it != null }) { log -> CloudLibrary.games(refresh, log) }
				?: throw IOException("Could not read your games from PlayStation")
			if(isSignedIn)
				gamesFile.writeText(lines)
			CloudGame.parse(lines)
		}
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
