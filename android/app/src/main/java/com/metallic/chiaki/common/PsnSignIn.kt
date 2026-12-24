// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.content.Context
import android.util.Log
import com.metallic.chiaki.cloud.CloudAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * The one PSN sign-in of the app. PSN gives out two keys for it: the token of PsnAccount only reaches the
 * account's own consoles, and CloudAccount's is for everything else, such as trophies. Both come from the same
 * sign-in page, are renewed together and leave together, so nobody has to know that there are two.
 */
object PsnSignIn
{
	private const val TAG = "PsnSignIn"

	enum class State
	{
		OUT,
		/** Only one of the keys is there: PSN refused the other one, or the app did not keep both yet. Signing in again brings it back. */
		NO_TROPHIES,
		NO_REMOTE_PLAY,
		COMPLETE
	}

	/**
	 * code: from the redirect of the sign-in page. cookies: what the page left for NPSSO_URL. Returns the base64
	 * Account ID. Closing the page does not stop it halfway, with the keys of two accounts.
	 */
	suspend fun signIn(context: Context, code: String, cookies: String?): String = withContext(NonCancellable + Dispatchers.IO) {
		val turn = begin()
		val account = PsnAccount.get(context)
		val tokens = account.exchange(code)
		val stored = ifCurrent(turn) {
			account.signIn(tokens)
			val more = CloudAccount.get(context)
			// Never keep the key of whoever was signed in before
			more.signOut()
			val npsso = npssoOf(cookies)
			if(npsso == null)
				Log.w(TAG, "The sign-in page left no NPSSO")
			// Remote Play works without it, and the app offers to sign in again where it is missed
			try
			{
				if(npsso != null && CloudAccount.isAvailable)
					more.signIn(npsso)
			}
			catch(e: Exception) { Log.e(TAG, "Could not store the NPSSO", e) }
		}
		if(!stored)
			throw IOException("Signed out, or in again, meanwhile")
		tokens.accountId
	}

	/** Counts sign-ins and sign-outs, so that the last one stands when an earlier sign-in is still waiting for PSN */
	private var turns = 0

	@Synchronized
	internal fun begin(): Int = ++turns

	/** Runs the change unless somebody signed in or out since begin(). Returns whether it ran. */
	@Synchronized
	internal fun ifCurrent(turn: Int, change: () -> Unit): Boolean
	{
		if(turn != turns)
			return false
		change()
		return true
	}

	@Synchronized
	fun signOut(context: Context)
	{
		begin()
		PsnAccount.get(context).signOut()
		CloudAccount.get(context).signOut()
	}

	fun state(context: Context) = stateOf(PsnAccount.get(context).isSignedIn, CloudAccount.get(context).isSignedIn, CloudAccount.isAvailable)

	/** A key that is there always counts, so that it can be removed */
	internal fun stateOf(remotePlay: Boolean, more: Boolean, moreAvailable: Boolean) = when
	{
		remotePlay && (more || !moreAvailable) -> State.COMPLETE
		remotePlay -> State.NO_TROPHIES
		more -> State.NO_REMOTE_PLAY
		else -> State.OUT
	}

	internal fun npssoOf(cookies: String?): String? = cookies?.split(';')?.map { it.trim() }
		?.firstOrNull { it.startsWith("npsso=") }?.removePrefix("npsso=")?.ifEmpty { null }
}
