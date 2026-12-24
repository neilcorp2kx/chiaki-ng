// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.metallic.chiaki.R
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.common.RegisteredHost
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** The last picture of a console's stream */
class LastPicture(val bitmap: Bitmap, val takenAtMs: Long)

/**
 * The last picture of each console's stream, for the Console home look. One file per console: a new
 * picture replaces the old one. They stay on this device (private to the app, not in backups).
 */
object LastPictures
{
	const val WIDTH = 1280
	const val HEIGHT = 720
	private const val MAX_BYTES = 200 * 1024
	private const val TAG = "LastPictures"

	/** All file access, in order: a picture saved before a delete never comes back after it */
	private val files = Executors.newSingleThreadExecutor()
	private val main by lazy { Handler(Looper.getMainLooper()) }

	private val _changes = MutableLiveData(0)
	/** Counts up when a picture was saved or deleted */
	val changes: LiveData<Int> get() = _changes

	private val validKey = Regex("[0-9a-f]{12}")

	/** The same console has the same key at home and over PSN. Null for a console that is not registered. */
	fun keyOf(host: RegisteredHost?): String? = host?.let { h -> h.serverMac.bytes.joinToString("") { "%02x".format(it) } }

	private fun directory(context: Context) = File(context.noBackupFilesDir, "last_pictures")
	private fun file(context: Context, key: String) = File(directory(context), "$key.jpg")

	fun save(context: Context, key: String, bitmap: Bitmap)
	{
		val app = context.applicationContext
		if(!validKey.matches(key))
			return
		files.execute {
			if(!Preferences(app).keepLastPicture)
				return@execute
			try
			{
				directory(app).mkdirs()
				// Written next to the old one and swapped in, so there is never half a picture
				val part = File(directory(app), "$key.part")
				part.writeBytes(encode(bitmap))
				if(!part.renameTo(file(app, key)))
					throw IOException("Could not replace the picture")
				changed()
			}
			catch(e: IOException)
			{
				Log.w(TAG, "Could not save the last picture", e)
			}
		}
	}

	private fun encode(bitmap: Bitmap): ByteArray
	{
		val out = ByteArrayOutputStream()
		for(quality in intArrayOf(85, 70, 55, 40, 25))
		{
			out.reset()
			bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
			if(out.size() <= MAX_BYTES)
				break
		}
		return out.toByteArray()
	}

	/** Calls back on the main thread, with null if there is no picture */
	fun load(context: Context, key: String, loaded: (LastPicture?) -> Unit)
	{
		val app = context.applicationContext
		files.execute {
			val file = file(app, key)
			val picture = if(validKey.matches(key) && file.isFile && Preferences(app).keepLastPicture)
				BitmapFactory.decodeFile(file.path)?.let { LastPicture(it, file.lastModified()) }
			else
				null
			main.post { loaded(picture) }
		}
	}

	fun delete(context: Context, key: String)
	{
		val app = context.applicationContext
		if(!validKey.matches(key))
			return
		files.execute {
			file(app, key).delete()
			changed()
		}
	}

	fun deleteAll(context: Context)
	{
		val app = context.applicationContext
		files.execute {
			directory(app).listFiles()?.forEach { it.delete() }
			changed()
		}
	}

	private fun changed() = main.post { _changes.value = (_changes.value ?: 0) + 1 }

	/** Loading screens and fades are mostly black and make a poor picture */
	fun isDark(bitmap: Bitmap): Boolean
	{
		val columns = 16
		val rows = 9
		return isDark(IntArray(columns * rows) {
			bitmap.getPixel((it % columns * 2 + 1) * bitmap.width / (columns * 2), (it / columns * 2 + 1) * bitmap.height / (rows * 2))
		})
	}

	/** True if fewer than one in eight of the ARGB samples are brighter than near black */
	fun isDark(samples: IntArray): Boolean = samples.count { argb ->
		val r = argb shr 16 and 0xff
		val g = argb shr 8 and 0xff
		val b = argb and 0xff
		(r * 54 + g * 183 + b * 19) / 256 > 24
	} * 8 < samples.size

	enum class Ago { NOW, MINUTES, HOURS, DAYS }

	fun ago(takenAtMs: Long, nowMs: Long): Pair<Ago, Int>
	{
		val minutes = ((nowMs - takenAtMs) / 60_000).coerceAtLeast(0)
		return when
		{
			minutes < 1 -> Ago.NOW to 0
			minutes < 60 -> Ago.MINUTES to minutes.toInt()
			minutes < 24 * 60 -> Ago.HOURS to (minutes / 60).toInt()
			else -> Ago.DAYS to (minutes / (24 * 60)).toInt()
		}
	}

	/** When a game was last played, in the same words */
	fun playedText(context: Context, playedAtMs: Long, nowMs: Long = System.currentTimeMillis()): String
	{
		val (unit, count) = ago(playedAtMs, nowMs)
		val plural = when(unit)
		{
			Ago.NOW -> return context.getString(R.string.home_played_now)
			Ago.MINUTES -> R.plurals.home_played_minutes
			Ago.HOURS -> R.plurals.home_played_hours
			Ago.DAYS -> R.plurals.home_played_days
		}
		return context.resources.getQuantityString(plural, count, count)
	}

	fun leftText(context: Context, takenAtMs: Long, nowMs: Long = System.currentTimeMillis()): String
	{
		val (unit, count) = ago(takenAtMs, nowMs)
		val plural = when(unit)
		{
			Ago.NOW -> return context.getString(R.string.home_left_now)
			Ago.MINUTES -> R.plurals.home_left_minutes
			Ago.HOURS -> R.plurals.home_left_hours
			Ago.DAYS -> R.plurals.home_left_days
		}
		return context.resources.getQuantityString(plural, count, count)
	}
}
