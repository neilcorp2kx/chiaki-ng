// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import com.metallic.chiaki.common.MacAddress
import com.metallic.chiaki.common.RegisteredHost
import com.metallic.chiaki.common.ext.hexToByteArray
import com.metallic.chiaki.lib.CreateError
import com.metallic.chiaki.lib.DiscoveryHost
import com.metallic.chiaki.lib.DiscoveryService
import com.metallic.chiaki.lib.DiscoveryServiceOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets

val DiscoveryHost.serverMac get() = this.hostId?.hexToByteArray()?.let {
	if(it.size == MacAddress.LENGTH)
		MacAddress(it)
	else
		null
}

/**
 * The registration of a console found on the local network. Never matched by name: anything on the
 * network can announce a name, and connecting sends it the registration key.
 */
fun List<RegisteredHost>.registrationOf(host: DiscoveryHost) = host.serverMac?.let { mac -> lastOrNull { it.serverMac == mac } }

/** Waits up to [waitMs] for the console of this registration to answer. What was already found counts even without a wait. */
suspend fun StateFlow<List<DiscoveryHost>>.firstOf(registeredHost: RegisteredHost, waitMs: Long): DiscoveryHost?
{
	val registration = listOf(registeredHost)
	fun List<DiscoveryHost>.console() = firstOrNull { it.hostAddr != null && registration.registrationOf(it) != null }
	return value.console() ?: withTimeoutOrNull(waitMs) { mapNotNull { it.console() }.first() }
}

/** Whether a console could be on the network this device uses: Wi-Fi or a cable, not mobile data */
fun Context.isOnLocalNetwork(): Boolean
{
	val manager = getSystemService(ConnectivityManager::class.java) ?: return false
	val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
	return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
}

class DiscoveryManager
{
	companion object
	{
		const val HOSTS_MAX: ULong = 16U
		const val DROP_PINGS: ULong = 3U
		const val PING_MS: ULong = 500U
		const val PORT = 987
		/** How long a console on the network gets to answer: four pings */
		const val LOOK_MS = 2_000L
		/** The least time when discovery is on already: Wi-Fi may have connected only just now */
		const val LOOK_AGAIN_MS = 2 * 500L + 100L
	}

	private var discoveryService: DiscoveryService? = null

	private val _discoveryActive = MutableStateFlow(false)
	val discoveryActive: StateFlow<Boolean> get() = _discoveryActive.asStateFlow()
	var active = false
		set(value)
		{
			field = value
			_discoveryActive.value = value
			updateService()
		}
	private var paused = false
	private var startedAt = 0L

	/** Looking for one console while [active] is off. Does not touch the user's setting; ends with [stopLooking] or [pause]. */
	private var looking = false

	private val _discoveredHosts = MutableStateFlow<List<DiscoveryHost>>(listOf())
	val discoveredHosts: StateFlow<List<DiscoveryHost>> get() = _discoveredHosts.asStateFlow()

	fun resume()
	{
		paused = false
		updateService()
	}

	fun pause()
	{
		paused = true
		looking = false
		updateService()
	}

	/**
	 * Looks for a registered console on the local network, also when [active] is off. If this finds it,
	 * discovery stays on, so that a resting console can be woken, until [stopLooking].
	 */
	suspend fun look(registeredHost: RegisteredHost): DiscoveryHost?
	{
		looking = true
		updateService()
		var found: DiscoveryHost? = null
		try
		{
			// A search that has been running for a while would most likely have found it already
			found = discoveredHosts.firstOf(registeredHost,
				(startedAt + LOOK_MS - SystemClock.elapsedRealtime()).coerceAtLeast(LOOK_AGAIN_MS))
		}
		finally
		{
			if(found == null)
				stopLooking()
		}
		return found
	}

	fun stopLooking()
	{
		looking = false
		updateService()
	}

	fun dispose()
	{
		active = false
	}

	fun sendWakeup(host: String, registKey: ByteArray, ps5: Boolean)
	{
		val registKeyString = registKey.indexOfFirst { it == 0.toByte() }.let { end -> registKey.copyOfRange(0, if(end >= 0) end else registKey.size) }.toString(StandardCharsets.UTF_8)
		val credential = try { registKeyString.toULong(16) } catch(e: NumberFormatException) {
			Log.e("DiscoveryManager", "Failed to convert registKey to int", e)
			return
		}
		DiscoveryService.wakeup(discoveryService, host, credential, ps5)
	}

	private fun updateService()
	{
		val wanted = (active || looking) && !paused
		if(wanted && discoveryService == null)
		{
			startedAt = SystemClock.elapsedRealtime()
			_discoveredHosts.value = listOf()
			try
			{
				discoveryService = DiscoveryService(DiscoveryServiceOptions(
					HOSTS_MAX, DROP_PINGS, PING_MS, InetSocketAddress("255.255.255.255", PORT)
				)) { hosts -> _discoveredHosts.value = hosts }
			}
			catch(e: CreateError)
			{
				Log.e("DiscoveryManager", "Failed to start Discovery Service: $e")
			}
		}
		else if(!wanted && discoveryService != null)
		{
			val service = discoveryService ?: return
			service.dispose()
			discoveryService = null
			if(!active)
				_discoveredHosts.value = listOf()
		}
	}
}
