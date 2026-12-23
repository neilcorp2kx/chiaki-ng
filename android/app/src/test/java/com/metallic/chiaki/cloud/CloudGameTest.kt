// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudGameTest
{
	private fun game(name: String, owned: Boolean = true) = CloudGame("ID-$name", owned, name, null)
	private fun names(games: List<CloudGame>) = games.map { it.name }

	@Test
	fun parsesLines()
	{
		val games = CloudGame.parse("A_00-ONE\towned\tAstro Bot\thttps://image/1\nB_00-TWO\tincluded\tDemon\u2019s Souls\t\n\nbroken line\n")
		assertEquals(listOf("A_00-ONE", "B_00-TWO"), games.map { it.productId })
		assertTrue(games[0].owned)
		assertEquals("https://image/1", games[0].coverUrl)
		assertFalse(games[1].owned)
		assertNull(games[1].coverUrl)
		assertTrue(CloudGame.parse("").isEmpty())
	}

	@Test
	fun searchIgnoresAccentsMarksAndCase()
	{
		val games = listOf(game("Pok\u00e9mon\u2122"), game("Demon\u2019s Souls"), game("DEATH STRANDING DIRECTOR\u2019S CUT"))
		assertEquals(listOf("Pok\u00e9mon\u2122"), names(CloudGame.search(games, "pokemon")))
		assertEquals(listOf("Demon\u2019s Souls"), names(CloudGame.search(games, "demons")))
		assertEquals(listOf("Demon\u2019s Souls"), names(CloudGame.search(games, "demon's so")))
		assertEquals(listOf("DEATH STRANDING DIRECTOR\u2019S CUT"), names(CloudGame.search(games, "cut death")))
		assertTrue(CloudGame.search(games, "zelda").isEmpty())
	}

	@Test
	fun searchPutsNamesThatStartWithTheTextFirst()
	{
		val games = listOf(game("Marvel's Spider-Man"), game("Spiderheck"), game("Astro Bot"))
		assertEquals(listOf("Spiderheck", "Marvel's Spider-Man"), names(CloudGame.search(games, "spider")))
		assertEquals(listOf("Astro Bot", "Marvel's Spider-Man", "Spiderheck"), names(CloudGame.search(games, "")))
	}
}
