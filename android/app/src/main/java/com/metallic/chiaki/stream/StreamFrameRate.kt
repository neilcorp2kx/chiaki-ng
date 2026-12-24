// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.stream

import android.os.Build
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlin.math.abs
import kotlin.math.roundToInt

object StreamFrameRate
{
	/** The rate last asked for, for the log */
	var requested: Float? = null
		private set

	/**
	 * The fastest of the screen's refresh rates that shows every frame of the stream equally long:
	 * 120 rather than 60 Hz for 60 fps, as a frame then waits less for the next refresh.
	 * The stream's own rate when none fits.
	 */
	fun best(fps: Int, refreshRates: List<Float>): Float =
		refreshRates.filter { rate ->
			val repeats = (rate / fps).roundToInt()
			repeats >= 1 && abs(rate / repeats - fps) < fps * 0.01f // 59.94 Hz is fine for 60 fps
		}.maxOrNull() ?: fps.toFloat()

	/** Asks Android for a screen refresh rate that suits the stream, for as long as the view has a surface */
	fun request(view: SurfaceView, fps: Int)
	{
		if(Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
			return
		view.holder.addCallback(object: SurfaceHolder.Callback {
			override fun surfaceCreated(holder: SurfaceHolder) { }
			override fun surfaceDestroyed(holder: SurfaceHolder) { }

			// Also after unfolding: the other screen can have other rates
			override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int)
			{
				val display = view.display ?: return
				val current = display.mode
				val rate = best(fps, display.supportedModes
					.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
					.map { it.refreshRate })
				requested = rate
				try { holder.surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE) }
				catch(e: RuntimeException) { Log.w("StreamFrameRate", "Refresh rate not accepted", e) }
			}
		})
	}
}
