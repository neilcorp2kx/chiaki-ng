// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.trophies

import android.os.SystemClock
import android.util.Log
import com.metallic.chiaki.R
import com.metallic.chiaki.cloud.CloudAccount
import com.metallic.chiaki.cloud.CloudSignInExpiredException
import com.metallic.chiaki.looks.TrophyPanel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Fills the trophy panel during a stream. A PS5 does not say which game it runs, so this shows the game
 * the account played last, and the player can choose another one.
 */
class StreamTrophies(
	private val panel: TrophyPanel,
	private val account: CloudAccount,
	private val scope: CoroutineScope,
	/** Whether the account is signed in for Remote Play only */
	private val isPartial: () -> Boolean,
	/** Opens the sign-in page, which hides the stream */
	private val signIn: () -> Unit)
{
	companion object
	{
		private const val TAG = "StreamTrophies"
		/** How long the play history counts as new, so opening the panel twice does not ask PSN twice */
		private const val HISTORY_MS = 2 * 60_000L
	}

	private var job: Job? = null
	private var games: List<RecentGame> = emptyList()
	private var gamesReadAt: Long? = null
	/** The player's own choice. It stands until another game is the last one played. */
	private var chosen: RecentGame? = null
	private var shown: GameTrophies? = null
	private var shownGame: RecentGame? = null

	init
	{
		panel.onChooseGame = { panel.showGames(games, shownGame) }
		panel.onGame = { game ->
			chosen = game
			load()
		}
		panel.onBackToTrophies = { shown?.let { panel.showTrophies(it, games.size > 1) } ?: load() }
	}

	fun open()
	{
		panel.show()
		load()
	}

	val isOpen get() = panel.isOpen

	/** @return whether it was open */
	fun close(): Boolean
	{
		if(!panel.isOpen)
			return false
		job?.cancel()
		panel.hide()
		return true
	}

	private fun load()
	{
		job?.cancel()
		if(!account.isSignedIn)
		{
			shown = null
			panel.showMessage(if(isPartial()) R.string.trophies_sign_in_again_body else R.string.trophies_sign_in_body, R.string.action_psn_sign_in, signIn)
			return
		}
		job = scope.launch {
			try
			{
				// What is there stays until the news arrives
				if(shown == null || chosen != null && chosen != shownGame)
					panel.showLoading()
				if(gamesReadAt.let { it == null || SystemClock.elapsedRealtime() - it > HISTORY_MS })
				{
					val newest = games.firstOrNull()
					games = account.recentGames(refresh = true)
					gamesReadAt = SystemClock.elapsedRealtime()
					if(newest != null && newest != games.firstOrNull())
						chosen = null
				}
				val game = chosen ?: games.firstOrNull()
				if(game == null)
				{
					panel.showMessage(R.string.trophies_no_games)
					return@launch
				}
				val trophies = account.trophies(game.titleId)
				shown = trophies
				shownGame = game
				if(trophies == null)
					panel.showNoTrophies(game, games.size > 1)
				else
					panel.showTrophies(trophies, games.size > 1)
			}
			catch(e: CloudSignInExpiredException)
			{
				shown = null
				panel.showMessage(R.string.trophies_expired, R.string.action_psn_sign_in, signIn)
			}
			catch(e: TrophiesBusyException) { panel.showMessage(R.string.trophies_busy) }
			catch(e: IOException)
			{
				Log.w(TAG, "Could not read the trophies", e)
				panel.showMessage(R.string.trophies_failed, R.string.cloud_error_retry) { load() }
			}
		}
	}
}

/** PSN answers no more questions of this account for a while */
class TrophiesBusyException: IOException("PSN is limiting requests")
