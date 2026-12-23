// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.cloud

import java.text.Normalizer
import java.util.Locale

/** A PS5 game the account can stream from the cloud */
data class CloudGame(
	val productId: String,
	/** In the account's library, so it can start. Otherwise the plan includes it, but it has to be added first. */
	val owned: Boolean,
	val name: String,
	val coverUrl: String?)
{
	/** The name as people type it: no accents, no ™ and the like, lower case */
	val searchName = searchable(name)

	companion object
	{
		private val MARKS = Regex("\\p{M}+")
		private val OTHER = Regex("[^\\p{L}\\p{N}]+")

		fun searchable(text: String): String =
			Normalizer.normalize(text.replace("™", "").replace("®", ""), Normalizer.Form.NFKD)
				.replace(MARKS, "").lowercase(Locale.ROOT)
				.replace("'", "").replace("’", "")
				.replace(OTHER, " ").trim()

		/** Lines of CoreNative.cloudGames(): product id, "owned" or "included", name, cover address */
		fun parse(lines: String): List<CloudGame> = lines.lineSequence().mapNotNull { line ->
			val fields = line.split('\t')
			if(fields.size < 4 || fields[0].isEmpty())
				null
			else
				CloudGame(fields[0], fields[1] == "owned", fields[2], fields[3].ifEmpty { null })
		}.toList()

		/** Games with all the words, those that start with the text first, then by name */
		fun search(games: List<CloudGame>, text: String): List<CloudGame>
		{
			val query = searchable(text)
			val words = query.split(' ').filter { it.isNotEmpty() }
			return games.filter { game -> words.all { it in game.searchName } }
				.sortedWith(compareBy({ query.isEmpty() || !it.searchName.startsWith(query) }, { it.searchName }))
		}
	}
}
