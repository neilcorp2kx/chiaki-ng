// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.regist

import com.metallic.chiaki.common.ext.padForSystemBars
import com.metallic.chiaki.looks.LookScreen
import com.metallic.chiaki.looks.applyAppStyle
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.view.Gravity
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.metallic.chiaki.R
import com.metallic.chiaki.cloud.CloudAccount
import com.metallic.chiaki.common.PsnAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Signs in to PSN in a WebView and returns the PSN Account ID (8 bytes, base64),
 * so it does not have to be looked up by hand. Same flow as the desktop GUI
 * (gui/src/psnaccountid.cpp). The tokens are kept in PsnAccount for Remote Play over PSN.
 */
class PsnLoginActivity: AppCompatActivity()
{
	companion object
	{
		const val EXTRA_ACCOUNT_ID = "psn_account_id"
		/** Sign in for streaming from the cloud (CloudAccount) instead of to the account's consoles */
		const val EXTRA_CLOUD = "cloud"

		// Where the sign-in page keeps the NPSSO, the token all other PSN sign-ins come from
		private const val NPSSO_URL = "https://ca.account.sony.com/api/v1/ssocookie"

		private const val TAG = "PsnLogin"

		private val REDIRECT_URI = PsnAccount.REDIRECT_URI
	}

	private lateinit var webView: WebView
	private lateinit var progressBar: ProgressBar
	private var codeHandled = false

	@SuppressLint("SetJavaScriptEnabled")
	override fun onCreate(savedInstanceState: Bundle?)
	{
		applyAppStyle(LookScreen.MAIN)
		super.onCreate(savedInstanceState)
		title = getString(R.string.title_psn_login)

		clearWebSession()

		webView = WebView(this)
		webView.settings.javaScriptEnabled = true
		webView.settings.domStorageEnabled = true
		// Some sign-in pages refuse embedded browsers that announce themselves as a WebView.
		webView.settings.userAgentString = webView.settings.userAgentString.replace("; wv", "")
		webView.webViewClient = object: WebViewClient() {
			override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
				handleUrl(request.url)

			override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?)
			{
				if(!handleUrl(Uri.parse(url)))
					progressBar.visibility = View.VISIBLE
			}

			override fun onPageFinished(view: WebView, url: String)
			{
				Log.i(TAG, "Loaded ${Uri.parse(url).host}${Uri.parse(url).path}")
				if(!codeHandled)
					progressBar.visibility = View.GONE
			}

			override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError)
			{
				if(request.isForMainFrame)
					Log.e(TAG, "Load error ${error.errorCode} ${error.description} for ${request.url.host}")
			}

			override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse)
			{
				if(request.isForMainFrame)
					Log.e(TAG, "HTTP ${response.statusCode} for ${request.url.host}${request.url.path}")
			}
		}
		webView.webChromeClient = object: WebChromeClient() {
			override fun onConsoleMessage(message: ConsoleMessage): Boolean
			{
				if(message.messageLevel() == ConsoleMessage.MessageLevel.ERROR)
					Log.w(TAG, "Page error: ${message.message().take(200)}")
				return true
			}
		}

		progressBar = ProgressBar(this).also { it.isIndeterminate = true }
		val root = FrameLayout(this)
		root.addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
		root.addView(progressBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
		setContentView(root)
		root.padForSystemBars()

		webView.loadUrl(PsnAccount.loginUrl())
	}

	override fun onDestroy()
	{
		webView.destroy()
		clearWebSession()
		super.onDestroy()
	}

	/** Returns true when the URL is the sign-in redirect and was taken over */
	private fun handleUrl(url: Uri): Boolean
	{
		if(!url.toString().startsWith(REDIRECT_URI))
			return false
		if(codeHandled)
			return true
		codeHandled = true
		webView.stopLoading()
		webView.visibility = View.INVISIBLE
		progressBar.visibility = View.VISIBLE

		val code = url.getQueryParameter("code")
		if(code.isNullOrEmpty())
		{
			showError(url.getQueryParameter("error_description") ?: url.getQueryParameter("error") ?: getString(R.string.psn_login_error_no_code))
			return true
		}

		if(intent.getBooleanExtra(EXTRA_CLOUD, false))
		{
			signInToCloud()
			return true
		}

		lifecycleScope.launch {
			try
			{
				val accountId = PsnAccount.get(this@PsnLoginActivity).signIn(code)
				setResult(RESULT_OK, Intent().putExtra(EXTRA_ACCOUNT_ID, accountId))
				finish()
			}
			catch(e: Exception)
			{
				Log.e(TAG, "Failed to get PSN Account ID", e)
				showError(e.message ?: e.toString())
			}
		}
		return true
	}

	/** Keeps the NPSSO for streaming from the cloud. It stays in this process: the result only says that it worked. */
	private fun signInToCloud()
	{
		val npsso = CookieManager.getInstance().getCookie(NPSSO_URL)
			?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("npsso=") }?.removePrefix("npsso=")
		clearWebSession()
		if(npsso.isNullOrEmpty())
		{
			showError(getString(R.string.cloud_error_no_token))
			return
		}
		lifecycleScope.launch {
			try
			{
				withContext(Dispatchers.IO) { CloudAccount.get(this@PsnLoginActivity).signIn(npsso) }
				setResult(RESULT_OK)
				finish()
			}
			catch(e: Exception)
			{
				Log.e(TAG, "Could not store the cloud sign-in", e)
				showError(getString(R.string.cloud_error_store))
			}
		}
	}

	private fun showError(message: String)
	{
		if(isFinishing)
			return
		MaterialAlertDialogBuilder(this)
			.setTitle(R.string.psn_login_error_title)
			.setMessage(message)
			.setPositiveButton(android.R.string.ok) { _, _ -> finish() }
			.setOnCancelListener { finish() }
			.show()
	}

	private fun clearWebSession()
	{
		CookieManager.getInstance().removeAllCookies(null)
		WebStorage.getInstance().deleteAllData()
	}
}
