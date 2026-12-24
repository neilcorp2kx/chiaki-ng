// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.metallic.chiaki.games.ConsoleGame
import com.metallic.chiaki.games.GameArtwork
import com.metallic.chiaki.games.GamePictures
import java.io.File

/**
 * Drawn pictures for made-up games. Files in files/art are used instead if they are there: 0-cover, 0-background,
 * 0-figure and 0-logo for the first game, and so on.
 */
class SampleGamePictures(private val context: Context): GamePictures
{
	private fun file(game: ConsoleGame, part: String): Bitmap? =
		File(context.filesDir, "art/${game.conceptId}-$part").takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

	private fun drawn(game: ConsoleGame, width: Int, height: Int): Bitmap
	{
		val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
		val hue = (game.name.hashCode() and 0xffff) % 360f
		Canvas(bitmap).drawPaint(Paint().apply {
			shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), Color.HSVToColor(floatArrayOf(hue, 0.7f, 0.35f)),
				Color.HSVToColor(floatArrayOf((hue + 50) % 360, 0.6f, 0.95f)), Shader.TileMode.CLAMP)
		})
		return bitmap
	}

	private fun logo(name: String): Bitmap
	{
		val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 90f; isFakeBoldText = true }
		val bitmap = Bitmap.createBitmap(paint.measureText(name).toInt() + 8, 110, Bitmap.Config.ARGB_8888)
		Canvas(bitmap).drawText(name, 4f, 84f, paint)
		return bitmap
	}

	/** The third game has no pictures at all */
	private val without = "2"

	override suspend fun cover(game: ConsoleGame): Bitmap? = file(game, "cover")
		?: if(game.conceptId == without) null else drawn(game, 360, 360).also {
			val logo = logo(game.name)
			val height = 340 * logo.height / logo.width
			Canvas(it).drawBitmap(logo, null, android.graphics.Rect(10, 40, 350, 40 + height), Paint(Paint.FILTER_BITMAP_FLAG))
		}

	override suspend fun artwork(game: ConsoleGame): GameArtwork?
	{
		file(game, "background")?.let { return GameArtwork(it, file(game, "figure"), file(game, "logo")) }
		return if(game.conceptId == without) null else GameArtwork(drawn(game, 1080, 608), null, logo(game.name))
	}
}
