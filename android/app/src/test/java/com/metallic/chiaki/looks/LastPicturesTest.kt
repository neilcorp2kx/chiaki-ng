// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import com.metallic.chiaki.looks.LastPictures.Ago
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LastPicturesTest
{
	private val black = 0xff000000.toInt()
	private val grey = 0xff808080.toInt()

	@Test
	fun blackScreen_isDark() = assertTrue(LastPictures.isDark(IntArray(144) { black }))

	@Test
	fun loadingSpinnerOnBlack_isDark() = assertTrue(LastPictures.isDark(IntArray(144) { if(it < 10) grey else black }))

	@Test
	fun nightScene_isKept() = assertFalse(LastPictures.isDark(IntArray(144) { if(it % 4 == 0) grey else black }))

	@Test
	fun ago_usesTheLargestUnit()
	{
		val minute = 60_000L
		assertEquals(Ago.NOW to 0, LastPictures.ago(0, 59_000))
		assertEquals(Ago.MINUTES to 1, LastPictures.ago(0, minute))
		assertEquals(Ago.MINUTES to 59, LastPictures.ago(0, 59 * minute))
		assertEquals(Ago.HOURS to 23, LastPictures.ago(0, 24 * 60 * minute - 1))
		assertEquals(Ago.DAYS to 1, LastPictures.ago(0, 24 * 60 * minute))
	}

	@Test
	fun ago_clockSetBack_isNow() = assertEquals(Ago.NOW to 0, LastPictures.ago(100_000, 0))
}
