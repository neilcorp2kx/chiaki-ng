// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.content.Context
import android.util.Log
import com.metallic.chiaki.cloud.CloudAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The one PSN sign-in of the app. PSN gives out two keys for it: the token of PsnAccount only reaches the
 * account's own consoles, and CloudAccount's is for everything else, such as trophies. Both come from the same
 * sign-in page, are renewed together and leave together, so nobody has to know that there are two.
 */
object PsnSignIn
{
	private const val TAG = "PsnSignIn"

	/** code: from the redirect of the sign-in page. cookies: what the page left for NPSSO_URL. Returns the base64 Account ID. */
	suspend fun signIn(context: Context, code: String, cookies: String?): String
	{
		val accountId = PsnAccount.get(context).signIn(code)
		withContext<Unit>(Dispatchers.IO) {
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
		return accountId
	}

	fun signOut(context: Context)
	{
		PsnAccount.get(context).signOut()
		CloudAccount.get(context).signOut()
	}

	/** Signed in before the app kept both keys, or PSN refused one since: signing in again brings it back */
	fun isPartial(context: Context) = PsnAccount.get(context).isSignedIn && CloudAccount.isAvailable && !CloudAccount.get(context).isSignedIn

	internal fun npssoOf(cookies: String?): String? = cookies?.split(';')?.map { it.trim() }
		?.firstOrNull { it.startsWith("npsso=") }?.removePrefix("npsso=")?.ifEmpty { null }
}
