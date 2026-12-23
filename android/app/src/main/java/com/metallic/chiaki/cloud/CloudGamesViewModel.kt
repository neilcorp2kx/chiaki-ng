// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.cloud

import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metallic.chiaki.lib.CloudLibrary
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException

class CloudGamesViewModel(private val account: CloudAccount): ViewModel()
{
	enum class Status { SIGNED_OUT, EXPIRED, LOADING, READY, FAILED }

	/** games: all there are so far, from the last time while LOADING */
	data class State(val status: Status, val games: List<CloudGame> = emptyList())

	private val _state = MutableLiveData<State>()
	val state: LiveData<State> get() = _state

	/** The games of the last time are showing, but new ones could not be read. Set back to false once shown. */
	val updateFailed = MutableLiveData(false)

	private var job: Job? = null

	init { load(refresh = false) }

	/** While loading: whether the account is open, so the progress means something */
	val progress: CloudLibrary.Progress? get() = if(CloudLibrary.isOpen) CloudLibrary.progress else null

	fun load(refresh: Boolean)
	{
		if(job?.isActive == true)
			return
		if(!account.isSignedIn)
		{
			// EXPIRED if there were games before: the account did not sign out itself
			_state.value = State(if(_state.value?.games.isNullOrEmpty()) Status.SIGNED_OUT else Status.EXPIRED)
			return
		}
		job = viewModelScope.launch {
			val saved = _state.value?.games?.takeIf { it.isNotEmpty() } ?: account.savedGames()
			_state.value = State(Status.LOADING, saved)
			_state.value = try
			{
				State(Status.READY, account.games(refresh))
			}
			catch(e: CloudSignInExpiredException)
			{
				State(Status.EXPIRED)
			}
			catch(e: IOException)
			{
				Log.w("CloudGames", "Could not load the games", e)
				updateFailed.value = saved.isNotEmpty()
				State(Status.FAILED, saved)
			}
		}
	}

	fun signOut()
	{
		job?.cancel()
		job = null
		account.signOut()
		_state.value = State(Status.SIGNED_OUT)
	}
}
