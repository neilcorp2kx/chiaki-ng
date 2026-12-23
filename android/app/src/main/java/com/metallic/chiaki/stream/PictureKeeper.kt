// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.stream

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import com.metallic.chiaki.looks.LastPictures

/**
 * Keeps the last picture of the stream for the consoles screen (LastPictures). It takes one from
 * time to time, because the picture is gone by the time the stream is closed, and writes the
 * newest to the device when the stream stops.
 */
class PictureKeeper(
	context: Context,
	private val key: String,
	private val surfaceView: () -> SurfaceView,
	/** Called on the main thread with each new picture */
	private val onPicture: (Bitmap) -> Unit)
{
	private val context = context.applicationContext
	private val handler = Handler(Looper.getMainLooper())
	private var running = false
	private var unsaved: Bitmap? = null

	private val tick = object: Runnable
	{
		override fun run()
		{
			take()
			handler.postDelayed(this, INTERVAL_MS)
		}
	}

	/** The stream shows a picture */
	fun start()
	{
		if(running)
			return
		running = true
		handler.postDelayed(tick, FIRST_MS)
	}

	/** Takes no more pictures and saves the newest */
	fun stop()
	{
		running = false
		handler.removeCallbacks(tick)
		save()
	}

	private fun save()
	{
		unsaved?.let { LastPictures.save(context, key, it) }
		unsaved = null
	}

	/** Takes a picture now, for example because the user is about to leave */
	fun take()
	{
		if(!running)
			return
		val view = surfaceView()
		if(!view.holder.surface.isValid)
			return
		val bitmap = Bitmap.createBitmap(LastPictures.WIDTH, LastPictures.HEIGHT, Bitmap.Config.ARGB_8888)
		try
		{
			PixelCopy.request(view, bitmap, { result ->
				if(result != PixelCopy.SUCCESS)
					Log.i(TAG, "No picture: PixelCopy result $result")
				else if(!LastPictures.isDark(bitmap))
				{
					unsaved = bitmap
					onPicture(bitmap)
					// Stopped while this one was on its way
					if(!running)
						save()
				}
			}, handler)
		}
		catch(e: IllegalArgumentException)
		{
			// The surface went away in the meantime
			Log.i(TAG, "No picture", e)
		}
	}

	companion object
	{
		private const val TAG = "PictureKeeper"
		private const val FIRST_MS = 3_000L
		private const val INTERVAL_MS = 20_000L
	}
}
