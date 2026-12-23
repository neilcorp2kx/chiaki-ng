// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.stream

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log

/**
 * Keeps Wi-Fi out of power saving while a stream is visible, so that packets do not wait for the
 * radio to wake up. Android applies it only on Wi-Fi, with the screen on and the app in front.
 */
class LowLatencyWifi(context: Context)
{
	private val lock = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.createWifiLock(
		@Suppress("DEPRECATION")
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF,
		"chiaki:stream")?.apply { setReferenceCounted(false) }

	fun acquire()
	{
		// Moonlight: some Samsung devices refuse it in spite of the permission
		try { lock?.acquire() }
		catch(e: SecurityException) { Log.w("LowLatencyWifi", "Wi-Fi lock refused", e) }
	}

	fun release()
	{
		if(lock?.isHeld == true)
			lock.release()
	}
}
