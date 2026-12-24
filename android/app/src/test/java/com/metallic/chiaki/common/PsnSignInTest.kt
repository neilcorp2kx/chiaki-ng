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
	fun missesNothingElseForIt()
	{
		assertNull(PsnSignIn.npssoOf(null))
		assertNull(PsnSignIn.npssoOf(""))
		assertNull(PsnSignIn.npssoOf("npsso="))
		assertNull(PsnSignIn.npssoOf("xnpsso=abc; npsso2=def"))
	}
}
