// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import com.metallic.chiaki.common.*
import com.metallic.chiaki.discovery.DiscoveryManager
import com.metallic.chiaki.discovery.registrationOf
import kotlinx.coroutines.Dispatchers
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.metallic.chiaki.cloud.CloudAccount
import com.metallic.chiaki.cloud.CloudSignInExpiredException
import com.metallic.chiaki.games.ConsoleGame
import com.metallic.chiaki.lib.PsnDevice
import com.metallic.chiaki.looks.LastPictures
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class MainViewModel(val database: AppDatabase, val preferences: Preferences, val psnAccount: PsnAccount, private val cloudAccount: CloudAccount): ViewModel()
{
	init
	{
		viewModelScope.launch(Dispatchers.IO) {
			try { database.registeredHostDao().sealPlainKeys() }
			catch(e: Exception) { Log.w("MainViewModel", "Could not seal the stored Remote Play keys", e) }
		}
	}

	private val psnDevices = MutableStateFlow<List<PsnDevice>>(emptyList())
	private val _psnError = MutableLiveData<String?>(null)
	/** Last error while listing the PSN consoles, null if none */
	val psnError: LiveData<String?> get() = _psnError
	private var psnRefreshJob: Job? = null

	fun refreshPsnConsoles()
	{
		if(!psnAccount.isSignedIn)
		{
			psnDevices.value = emptyList()
			return
		}
		if(psnRefreshJob?.isActive == true)
			return
		psnRefreshJob = viewModelScope.launch {
			try
			{
				psnDevices.value = psnAccount.listConsoles()
				_psnError.value = null
			}
			catch(e: Exception)
			{
				Log.w("MainViewModel", "Could not list PSN consoles", e)
				if(!psnAccount.isSignedIn)
					psnDevices.value = emptyList()
				_psnError.value = e.message ?: e.toString()
			}
		}
	}

	private val _games = MutableLiveData<Map<String, List<ConsoleGame>>>(emptyMap())
	/** The games played lately on the registered PS5 consoles, by their MAC address as in LastPictures.keyOf */
	val games: LiveData<Map<String, List<ConsoleGame>>> get() = _games
	private var gamesJob: Job? = null
	private var gamesReadAt: Long? = null
	private var gamesReadFor: List<Pair<String, String>> = emptyList()

	/** Shows the games of the last time at once, and asks PSN for news unless it did so a moment ago */
	fun refreshGames()
	{
		if(!CloudAccount.isAvailable || !cloudAccount.isSignedIn)
		{
			gamesJob?.cancel()
			gamesReadAt = null
			_games.value = emptyMap()
			return
		}
		if(gamesJob?.isActive == true)
			return
		gamesJob = viewModelScope.launch {
			val consoles = withContext(Dispatchers.IO) { database.registeredHostDao().getAll().first() }
				.filter { it.target.isPS5 }
				.mapNotNull { host -> LastPictures.keyOf(host)?.let { it to (host.serverNickname ?: "") } }
			if(consoles.isEmpty())
			{
				_games.value = emptyMap()
				return@launch
			}
			if(_games.value.isNullOrEmpty())
				_games.value = cloudAccount.savedConsoleGames().groupBy { it.console }
			val now = SystemClock.elapsedRealtime()
			if(consoles == gamesReadFor && gamesReadAt.let { it != null && now - it < GAMES_FRESH_MS })
				return@launch
			try
			{
				_games.value = cloudAccount.consoleGames(consoles).groupBy { it.console }
				gamesReadFor = consoles
				gamesReadAt = now
			}
			catch(e: CloudSignInExpiredException) { _games.value = emptyMap() }
			// The games of the last time are still good to have
			catch(e: IOException) { Log.w("MainViewModel", "Could not read the games", e) }
		}
	}

	private companion object
	{
		const val GAMES_FRESH_MS = 60_000L
	}

	/** The PSN console with this name, if signed in */
	fun psnDeviceNamed(name: String?) = name?.let { n -> psnDevices.value.firstOrNull { it.name == n } }

	val discoveryManager = DiscoveryManager().also {
		it.active = preferences.discoveryEnabled
		viewModelScope.launch {
			it.discoveryActive.collect { active ->
				preferences.discoveryEnabled = active
			}
		}
	}

	val displayHosts by lazy {
		combine(
			database.manualHostDao().getAll(),
			database.registeredHostDao().getAll(),
			discoveryManager.discoveredHosts,
			discoveryManager.discoveryActive,
			psnDevices
		) { manualHosts, registeredHosts, foundHosts, discoveryActive, psnDevices ->
			// With discovery off, a search for one console (DiscoveryManager.look) must not change the list
			val discoveredHosts = if(discoveryActive) foundHosts else emptyList()
			val idRegisteredHosts = registeredHosts.associateBy { it.id }
			val nicknameRegisteredHosts = registeredHosts.associateBy { it.serverNickname }
			val discoveredNames = discoveredHosts.mapNotNull { it.hostName }.toSet()
			discoveredHosts.map {
				DiscoveredDisplayHost(registeredHosts.registrationOf(it), it)
			} +
			// Like the desktop GUI: a console found on the local network is used directly instead of over PSN.
			psnDevices.filter { it.name !in discoveredNames }.map {
				PsnDisplayHost(nicknameRegisteredHosts[it.name], it)
			} +
			manualHosts.map {
				ManualDisplayHost(it.registeredHost?.let { id -> idRegisteredHosts[id] }, it)
			}
		}.asLiveData()
	}

	val discoveryActive by lazy {
		discoveryManager.discoveryActive.asLiveData()
	}

	fun deleteManualHost(manualHost: ManualHost)
	{
		viewModelScope.launch(Dispatchers.IO) {
			try {
				database.manualHostDao().delete(manualHost)
			} catch(_: Exception) {}
		}
	}

	override fun onCleared()
	{
		super.onCleared()
		discoveryManager.dispose()
	}
}
