// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.games

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Starts a game for a stream that is connecting. The console is asked at once, so the game may be there when the
 * picture comes. If it did not start, for example because the console was still waking up or wanted the passcode
 * first, it is asked once more when the stream runs. The stream itself never waits for the game.
 */
class GameLaunch(
	private val scope: CoroutineScope,
	/** Asks the console and returns whether the game started, or may still */
	private val start: suspend () -> Boolean,
	private val onFailed: () -> Unit)
{
	private var first: Job? = null
	private var started = false
	private var askAgain = false
	private var connected = false

	fun begin()
	{
		first = scope.launch { started = start() }
	}

	/** The console did nothing before it had its passcode */
	fun passcodeAsked()
	{
		askAgain = true
	}

	/** The stream runs. Reconnecting later does not start the game again. */
	fun connected()
	{
		if(connected)
			return
		connected = true
		scope.launch {
			first?.join()
			if((!started || askAgain) && !start())
				onFailed()
		}
	}
}
