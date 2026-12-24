// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.games

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.metallic.chiaki.cloud.CloudAccount
import com.metallic.chiaki.cloud.CoverLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.IOException

/** The wide art of a game, loaded. Drawn by GameFrameView. */
class GameArtwork(val background: Bitmap, val figure: Bitmap?, val logo: Bitmap?)

/** Where the consoles screen gets the pictures of the games. Null when there is none, or it cannot be loaded now. */
interface GamePictures
{
	suspend fun cover(game: ConsoleGame): Bitmap?
	suspend fun artwork(game: ConsoleGame): GameArtwork?
}

/** From PlayStation's store, kept in the cache directory */
class StoreGamePictures(context: Context, scope: CoroutineScope, private val account: CloudAccount): GamePictures
{
	private companion object
	{
		const val WIDE = 1080
		const val LOGO = 720
	}

	private val loader = CoverLoader(context, scope)
	private val artworks = mutableMapOf<String, GameArtwork>()

	override suspend fun cover(game: ConsoleGame) = game.coverUrl?.let { loader.bitmap(it) }

	override suspend fun artwork(game: ConsoleGame): GameArtwork?
	{
		val concept = game.conceptId ?: return null
		artworks[concept]?.let { return it }
		val art = try { account.gameArt(concept) }
			catch(e: IOException)
			{
				Log.w("GamePictures", "Could not read the art of a game", e)
				null
			} ?: return null
		return coroutineScope {
			val background = async { loader.bitmap(art.background, WIDE) }
			val figure = async { art.figure?.let { loader.bitmap(it, WIDE) } }
			val logo = async { art.logo?.let { loader.bitmap(it, LOGO) } }
			val loaded = background.await()?.let { GameArtwork(it, figure.await(), logo.await()) }
			// A few wide pictures are enough: they are quickly back from the cache directory
			if(loaded != null)
			{
				if(artworks.size >= 4)
					artworks.remove(artworks.keys.first())
				artworks[concept] = loaded
			}
			loaded
		}
	}
}
