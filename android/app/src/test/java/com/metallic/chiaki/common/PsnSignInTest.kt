// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PsnSignInTest
{
	@Test
	fun findsTheNpssoAmongTheCookies()
	{
		assertEquals("abc=1", PsnSignIn.npssoOf("a=b; npsso=abc=1; bid=2"))
		assertEquals("abc", PsnSignIn.npssoOf("npsso=abc"))
	}

	@Test
	fun aKeyThatIsThereCanAlwaysBeRemoved()
	{
		assertEquals(PsnSignIn.State.OUT, PsnSignIn.stateOf(remotePlay = false, more = false, moreAvailable = true))
		assertEquals(PsnSignIn.State.NO_REMOTE_PLAY, PsnSignIn.stateOf(remotePlay = false, more = true, moreAvailable = true))
		assertEquals(PsnSignIn.State.NO_REMOTE_PLAY, PsnSignIn.stateOf(remotePlay = false, more = true, moreAvailable = false))
	}

	@Test
	fun asksForASecondSignInOnlyWhereItHelps()
	{
		assertEquals(PsnSignIn.State.NO_TROPHIES, PsnSignIn.stateOf(remotePlay = true, more = false, moreAvailable = true))
		assertEquals(PsnSignIn.State.COMPLETE, PsnSignIn.stateOf(remotePlay = true, more = false, moreAvailable = false))
		assertEquals(PsnSignIn.State.COMPLETE, PsnSignIn.stateOf(remotePlay = true, more = true, moreAvailable = true))
	}

	@Test
	fun theLastSignInOrOutStands()
	{
		val stored = mutableListOf<String>()
		val first = PsnSignIn.begin()
		val second = PsnSignIn.begin()
		assertEquals(true, PsnSignIn.ifCurrent(second) { stored += "second" })
		assertEquals(false, PsnSignIn.ifCurrent(first) { stored += "first" })
		// Signing out begins a turn too
		PsnSignIn.begin()
		assertEquals(false, PsnSignIn.ifCurrent(second) { stored += "after signing out" })
		assertEquals(listOf("second"), stored)
	}

	@Test
	fun missesNothingElseForIt()
	{
		assertNull(PsnSignIn.npssoOf(null))
		assertNull(PsnSignIn.npssoOf(""))
		assertNull(PsnSignIn.npssoOf("npsso="))
		assertNull(PsnSignIn.npssoOf("xnpsso=abc; npsso2=def"))
	}
}
