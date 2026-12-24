// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.trophies

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameTrophiesTest
{
	private val lines = listOf(
		"Lanternfall\t2\t7",
		"0\tplatinum\t\t\t\t\t\t0.600000\tLamplighter\tEarn every other trophy",
		"1\tbronze\t\t\t\t18\t20\t31.000000\tKeeper\tLight every lamp",
		"2\tsilver\t\t\t\t3\t12\t18.400000\tOld roads\tFind the paths",
		"3\tgold\t\t\thidden\t9\t10\t4.200000\tSecret\tDo the secret thing",
		"4\tbronze\tearned\t1000\thidden\t\t\t97.100000\tFirst\tEarned first",
		"5\tbronze\tearned\t2000\t\t5\t5\t\tSecond\tEarned second",
		"6\tsilver\t\t\t\t11\t12\t\tNearly\t")

	@Test
	fun readsWhatTheEngineWrites()
	{
		val game = GameTrophies.parse(lines)!!
		assertEquals("Lanternfall", game.name)
		assertEquals(2, game.earned)
		assertEquals(7, game.total)
		assertEquals(7, game.trophies.size)
		assertEquals(Trophy(1, Trophy.Grade.BRONZE, false, null, false, 18, 20, 31.0, "Keeper", "Light every lamp"), game.trophies[1])
		assertEquals(Trophy(4, Trophy.Grade.BRONZE, true, 1000, true, null, null, 97.1, "First", "Earned first"), game.trophies[4])
		assertEquals("", game.trophies[6].detail)
	}

	@Test
	fun nearestFirstThenTheMostCommonThenTheLatestEarned()
	{
		val sections = GameTrophies.parse(lines)!!.sections()
		assertEquals(listOf(6, 1), sections.near.map { it.id })
		assertEquals(listOf(2, 3, 0), sections.open.map { it.id })
		assertEquals(listOf(5, 4), sections.earned.map { it.id })
	}

	@Test
	fun aHiddenTrophyIsSecretOnlyUntilItIsEarned()
	{
		val game = GameTrophies.parse(lines)!!
		assertTrue(game.trophies[3].isSecret)
		assertFalse(game.trophies[4].isSecret)
	}

	@Test
	fun skipsWhatItCannotRead()
	{
		assertNull(GameTrophies.parse(emptyList()))
		assertNull(GameTrophies.parse(listOf("Name only")))
		assertEquals(0, GameTrophies.parse(listOf("Game\t0\t1", "nonsense"))!!.trophies.size)
		assertEquals(listOf(RecentGame("PPSA01234_00", "Lanternfall")), RecentGame.parse(listOf("PPSA01234_00\tLanternfall", "", "\tNo id")))
	}

	@Test
	fun aCountWithoutATargetIsNoProgress()
	{
		val trophy = Trophy(0, Trophy.Grade.BRONZE, false, null, false, 5, null, null, "", "")
		assertNull(trophy.progress)
		assertNull(trophy.copy(target = 0).progress)
		assertEquals(1f, trophy.copy(target = 4).progress)
	}
}
