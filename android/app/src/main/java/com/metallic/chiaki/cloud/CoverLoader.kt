// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.cloud

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import com.metallic.chiaki.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Loads cover pictures into image views, from memory, the cache directory or the store's image servers */
class CoverLoader(context: Context, private val scope: CoroutineScope)
{
	companion object
	{
		private const val WIDTH = 360
		private const val RESIZING_HOST = "https://image.api.playstation.com/"
		private const val MAX_BYTES = 4 * 1024 * 1024
		private const val PARALLEL = 6
	}

	private val dir = File(context.cacheDir, "covers").also { it.mkdirs() }
	private val memory = object: LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
		override fun sizeOf(key: String, value: Bitmap) = value.byteCount
	}
	private val permits = Semaphore(PARALLEL)

	fun load(url: String?, view: ImageView)
	{
		(view.getTag(R.id.cover_job) as? Job)?.cancel()
		view.setTag(R.id.cover_job, null)
		val cached = url?.let { memory.get(it) }
		view.setImageBitmap(cached)
		if(url == null || cached != null)
			return
		view.setTag(R.id.cover_job, scope.launch { bitmap(url)?.let { view.setImageBitmap(it) } })
	}

	/** A picture at least this wide, if the store has it. Null if it cannot be loaded. */
	suspend fun bitmap(url: String, width: Int = WIDTH): Bitmap?
	{
		val key = keyOf(url, width)
		memory.get(key)?.let { return it }
		if(!url.startsWith("https://"))
			return null
		return permits.withPermit { withContext(Dispatchers.IO) { read(url, width) } }?.also { memory.put(key, it) }
	}

	private fun keyOf(url: String, width: Int) = if(width == WIDTH) url else "$url $width"

	private fun read(url: String, width: Int): Bitmap?
	{
		val name = MessageDigest.getInstance("SHA-256").digest(keyOf(url, width).toByteArray()).joinToString("") { "%02x".format(it) }
		val file = File(dir, name)
		return try
		{
			if(!file.exists())
				download(url, width, file)
			decode(file, width) ?: null.also { file.delete() }
		}
		catch(e: IOException) { null }
	}

	private fun download(url: String, width: Int, file: File)
	{
		val sized = if(url.startsWith(RESIZING_HOST) && '?' !in url) "$url?w=$width" else url
		val connection = URL(sized).openConnection() as HttpURLConnection
		try
		{
			connection.connectTimeout = 15000
			connection.readTimeout = 15000
			if(connection.responseCode != 200)
				throw IOException("HTTP ${connection.responseCode}")
			val tmp = File.createTempFile("cover", null, dir)
			try
			{
				connection.inputStream.use { input -> tmp.outputStream().use { output ->
					val buffer = ByteArray(16384)
					var total = 0
					while(true)
					{
						val count = input.read(buffer)
						if(count < 0)
							break
						total += count
						if(total > MAX_BYTES)
							throw IOException("Cover too large")
						output.write(buffer, 0, count)
					}
				} }
				if(!tmp.renameTo(file))
					throw IOException("Could not store the cover")
			}
			finally { tmp.delete() }
		}
		finally { connection.disconnect() }
	}

	private fun decode(file: File, width: Int): Bitmap?
	{
		val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
		BitmapFactory.decodeFile(file.path, bounds)
		if(bounds.outWidth <= 0)
			return null
		var sample = 1
		while(bounds.outWidth / (sample * 2) >= width)
			sample *= 2
		return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
	}
}
