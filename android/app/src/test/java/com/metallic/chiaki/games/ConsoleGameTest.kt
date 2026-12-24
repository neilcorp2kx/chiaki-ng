// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.games

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConsoleGameTest
{
	private val lines = listOf(
		"aabbccddee01\tPPSA01234_00\tLanternfall\thttps://image.example/a.png\t10001\t1766000000000",
		"aabbccddee01\tCUSA00001_00\tOld game\t\t\t")
	private val games = listOf(
		ConsoleGame("aabbccddee01", "PPSA01234_00", "Lanternfall", "https://image.example/a.png", "10001", 1766000000000),
		ConsoleGame("aabbccddee01", "CUSA00001_00", "Old game", null, null, null))

	@Test
	fun readsWhatTheEngineWrites() = assertEquals(games, ConsoleGame.parse(lines))

	@Test
	fun readsWhatItWrites() = assertEquals(games, ConsoleGame.parse(ConsoleGame.format(games).lines()))

	@Test
	fun skipsWhatItCannotRead() =
		assertEquals(emptyList<ConsoleGame>(), ConsoleGame.parse(listOf("", "nonsense", "\tPPSA01234_00\tNo console\t\t\t", "aabbccddee01\t\tNo title\t\t\t")))

	@Test
	fun artIsLayersOrOnePicture()
	{
		assertEquals(GameArt("bg", "figure", "logo"), GameArt.parse("bg\tfigure\tlogo"))
		assertEquals(GameArt("cover", null, "logo"), GameArt.parse("cover\t\tlogo"))
		assertEquals(GameArt("cover", null, null), GameArt.parse("cover\t\t"))
		assertNull(GameArt.parse("\t\tlogo"))
		assertNull(GameArt.parse("cover"))
	}
}
