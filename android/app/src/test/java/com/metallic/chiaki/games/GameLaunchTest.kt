// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.games

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class GameLaunchTest
{
	/** Runs the steps with these answers of the console. Returns how often it was asked, and how often that failed for good. */
	private fun run(vararg answers: Boolean, steps: suspend (GameLaunch) -> Unit): Pair<Int, Int>
	{
		var asked = 0
		var failed = 0
		runBlocking {
			coroutineScope {
				steps(GameLaunch(this, start = { answers[asked++] }, onFailed = { failed++ }))
			}
		}
		return asked to failed
	}

	@Test
	fun asksOnceWhenTheGameStarts() = assertEquals(1 to 0, run(true) { it.begin(); yield(); it.connected() })

	@Test
	fun asksAgainWhenTheConsoleWasNotReady() = assertEquals(2 to 0, run(false, true) { it.begin(); yield(); it.connected() })

	@Test
	fun saysSoWhenItDoesNotStartAtAll() = assertEquals(2 to 1, run(false, false) { it.begin(); yield(); it.connected() })

	@Test
	fun asksAgainAfterAPasscode() = assertEquals(2 to 0, run(true, true) { it.begin(); yield(); it.passcodeAsked(); it.connected() })

	@Test
	fun reconnectingDoesNotStartItAgain() = assertEquals(1 to 0, run(true) { it.begin(); yield(); it.connected(); it.connected(); yield(); it.connected() })

	@Test
	fun doesNotAskTwiceAtTheSameTime()
	{
		var asked = 0
		runBlocking {
			val answer = CompletableDeferred<Boolean>()
			coroutineScope {
				val launch = GameLaunch(this, start = { asked++; answer.await() }, onFailed = {})
				launch.begin()
				yield()
				// The stream is faster than the console's answer
				launch.connected()
				yield()
				assertEquals(1, asked)
				answer.complete(true)
			}
		}
		assertEquals(1, asked)
	}
}
