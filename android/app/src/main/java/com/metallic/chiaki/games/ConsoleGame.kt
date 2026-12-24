// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.games

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/** A game on one of the account's PS5 consoles, as PSN lists it */
@Parcelize
data class ConsoleGame(
	/** The console's MAC address as twelve hex digits, like LastPictures.keyOf */
	val console: String,
	/** The release, such as PPSA01234_00 */
	val titleId: String,
	val name: String,
	/** A square picture that usually has the game's logo on it */
	val coverUrl: String?,
	/** What the store files its art under */
	val conceptId: String?,
	val playedAtMs: Long?): Parcelable
{
	companion object
	{
		/** Lines of CoreNative.consoleGames() after the first */
		fun parse(lines: List<String>): List<ConsoleGame> = lines.mapNotNull { line ->
			val fields = line.split('\t')
			if(fields.size < 6 || fields[0].isEmpty() || fields[1].isEmpty())
				null
			else
				ConsoleGame(fields[0], fields[1], fields[2], fields[3].ifEmpty { null }, fields[4].ifEmpty { null }, fields[5].toLongOrNull())
		}

		/** What parse() reads */
		fun format(games: List<ConsoleGame>): String = games.joinToString("\n") {
			listOf(it.console, it.titleId, it.name, it.coverUrl ?: "", it.conceptId ?: "", it.playedAtMs?.toString() ?: "").joinToString("\t")
		}
	}
}

/** Addresses of the store's wide art of a game */
data class GameArt(
	val background: String,
	/** In front of the background, or null when that is one finished picture */
	val figure: String?,
	val logo: String?)
{
	companion object
	{
		/** The line of CoreNative.gameArt() after the first */
		fun parse(line: String): GameArt?
		{
			val fields = line.split('\t')
			if(fields.size < 3 || fields[0].isEmpty())
				return null
			return GameArt(fields[0], fields[1].ifEmpty { null }, fields[2].ifEmpty { null })
		}
	}
}

/** What came of asking a console to start a game */
enum class StartOutcome
{
	STARTED,
	/** The console said no */
	REFUSED,
	/** It did not say in time; the game may still come */
	LATE,
	/** It is not on this console */
	NOT_THERE
}
