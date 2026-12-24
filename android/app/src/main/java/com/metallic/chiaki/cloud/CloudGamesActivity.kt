// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.cloud

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.metallic.chiaki.R
import com.metallic.chiaki.common.PsnSignIn
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.common.ext.padForSystemBars
import com.metallic.chiaki.common.ext.viewModelFactory
import com.metallic.chiaki.databinding.ActivityCloudGamesBinding
import com.metallic.chiaki.databinding.ItemCloudGameBinding
import com.metallic.chiaki.lib.CloudLibrary
import com.metallic.chiaki.lib.ConnectInfo
import com.metallic.chiaki.looks.applyAppStyle
import com.metallic.chiaki.looks.applyLookTitleFont
import com.metallic.chiaki.regist.PsnLoginActivity
import com.metallic.chiaki.stream.StreamActivity
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.math.max

/** The PS5 games the account can stream from the cloud: search, choose and play */
class CloudGamesActivity: AppCompatActivity()
{
	companion object
	{
		private const val STATE_INCLUDED = "included"
		private const val STORE_URL = "https://store.playstation.com/product/"
		private const val COLUMN_DP = 148f
	}

	private lateinit var binding: ActivityCloudGamesBinding
	private lateinit var viewModel: CloudGamesViewModel
	private lateinit var covers: CoverLoader
	private val adapter = Adapter()
	/** Showing the games of the plan, not the library's */
	private var included = false

	private val handler = Handler(Looper.getMainLooper())
	private val progressRunnable = object: Runnable
	{
		override fun run()
		{
			showProgress()
			handler.postDelayed(this, 500)
		}
	}

	private val signIn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
		if(result.resultCode == RESULT_OK)
			viewModel.load(refresh = false)
	}

	override fun onCreate(savedInstanceState: Bundle?)
	{
		applyAppStyle()
		super.onCreate(savedInstanceState)
		included = savedInstanceState?.getBoolean(STATE_INCLUDED) ?: false
		viewModel = ViewModelProvider(this, viewModelFactory { CloudGamesViewModel(CloudAccount.get(this)) })[CloudGamesViewModel::class.java]
		covers = CoverLoader(applicationContext, lifecycleScope)

		binding = ActivityCloudGamesBinding.inflate(layoutInflater)
		setContentView(binding.root)
		val background = TypedValue()
		if(theme.resolveAttribute(R.attr.lookSettingsBackground, background, true) && background.resourceId != 0)
			binding.root.background = ContextCompat.getDrawable(this, background.resourceId)
		binding.root.padForSystemBars()
		binding.titleTextView.applyLookTitleFont()
		binding.messageTitleTextView.applyLookTitleFont()

		binding.backButton.setOnClickListener { finish() }
		binding.moreButton.setOnClickListener { showMenu() }
		binding.searchEditText.doAfterTextChanged { showGames(scrollUp = true) }
		binding.ownedTab.setOnClickListener { selectTab(false) }
		binding.includedTab.setOnClickListener { selectTab(true) }

		val layoutManager = GridLayoutManager(this, 2)
		binding.gamesRecyclerView.layoutManager = layoutManager
		binding.gamesRecyclerView.adapter = adapter
		binding.gamesRecyclerView.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
			val spans = max(2, (v.width / resources.displayMetrics.density / COLUMN_DP).toInt())
			if(layoutManager.spanCount != spans)
				v.post { layoutManager.spanCount = spans }
		}
		viewModel.state.observe(this) { show(it) }
		viewModel.updateFailed.observe(this) { failed ->
			if(failed)
			{
				viewModel.updateFailed.value = false
				Toast.makeText(this, R.string.cloud_update_failed, Toast.LENGTH_LONG).show()
			}
		}
	}

	override fun onSaveInstanceState(outState: Bundle)
	{
		super.onSaveInstanceState(outState)
		outState.putBoolean(STATE_INCLUDED, included)
	}

	override fun onStart()
	{
		super.onStart()
		if(viewModel.state.value?.status == CloudGamesViewModel.Status.LOADING)
			handler.post(progressRunnable)
	}

	override fun onStop()
	{
		super.onStop()
		handler.removeCallbacks(progressRunnable)
	}

	override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean
	{
		if(keyCode == KeyEvent.KEYCODE_BUTTON_L1 || keyCode == KeyEvent.KEYCODE_BUTTON_R1)
		{
			if(binding.filterLayout.isVisible && event.repeatCount == 0)
				selectTab(keyCode == KeyEvent.KEYCODE_BUTTON_R1)
			return true
		}
		return super.onKeyDown(keyCode, event)
	}

	private fun selectTab(included: Boolean)
	{
		this.included = included
		showGames(scrollUp = true)
	}

	private fun show(state: CloudGamesViewModel.State)
	{
		val loading = state.status == CloudGamesViewModel.Status.LOADING
		binding.loadingLayout.isVisible = loading
		handler.removeCallbacks(progressRunnable)
		if(loading)
			handler.post(progressRunnable)
		binding.moreButton.isVisible = state.status != CloudGamesViewModel.Status.SIGNED_OUT && state.status != CloudGamesViewModel.Status.EXPIRED
		binding.filterLayout.isVisible = state.games.isNotEmpty()
		showGames(scrollUp = false)
	}

	private fun showGames(scrollUp: Boolean)
	{
		val state = viewModel.state.value ?: return
		val (owned, plan) = state.games.partition { it.owned }
		val text = binding.searchEditText.text.toString()
		val ownedFound = CloudGame.search(owned, text)
		val planFound = CloudGame.search(plan, text)
		binding.ownedTab.text = getString(R.string.cloud_tab_count, getString(R.string.cloud_tab_owned), ownedFound.size)
		binding.includedTab.text = getString(R.string.cloud_tab_count, getString(R.string.cloud_tab_included), planFound.size)
		binding.ownedTab.isSelected = !included
		binding.includedTab.isSelected = included
		val found = if(included) planFound else ownedFound
		adapter.submitList(found) { if(scrollUp) binding.gamesRecyclerView.scrollToPosition(0) }

		when(state.status)
		{
			CloudGamesViewModel.Status.SIGNED_OUT ->
				message(getString(R.string.cloud_signed_out_title), getString(R.string.cloud_signed_out_body), R.string.action_psn_login) { openSignIn() }
			CloudGamesViewModel.Status.EXPIRED ->
				message(getString(R.string.cloud_expired_title), getString(R.string.cloud_expired_body), R.string.action_psn_login) { openSignIn() }
			else -> when
			{
				found.isNotEmpty() -> binding.messageLayout.isVisible = false
				state.games.isEmpty() && state.status == CloudGamesViewModel.Status.LOADING -> message(null, getString(R.string.cloud_loading_first))
				state.games.isEmpty() && state.status == CloudGamesViewModel.Status.FAILED ->
					message(getString(R.string.cloud_error_title), null, R.string.cloud_error_retry) { viewModel.load(refresh = false) }
				text.isNotBlank() && ownedFound.size + planFound.size > 0 ->
					message(null, getString(R.string.cloud_no_match_here, text.trim()), if(included) R.string.cloud_show_owned else R.string.cloud_show_included) { selectTab(!included) }
				text.isNotBlank() -> message(null, getString(R.string.cloud_no_match, text.trim()))
				else -> message(null, getString(if(included) R.string.cloud_none_included else R.string.cloud_none_owned))
			}
		}
	}

	private fun message(title: String?, body: String?, button: Int? = null, action: () -> Unit = {})
	{
		binding.messageLayout.isVisible = true
		binding.messageTitleTextView.text = title
		binding.messageTitleTextView.isVisible = title != null
		binding.messageBodyTextView.text = body
		binding.messageBodyTextView.isVisible = body != null
		binding.messageButton.isVisible = button != null
		button?.let { binding.messageButton.setText(it) }
		binding.messageButton.setOnClickListener { action() }
	}

	private fun showProgress()
	{
		val progress = viewModel.progress
		// The core's catalog::FetchStep
		val text = getString(when(progress?.step)
		{
			null, 0, 1 -> R.string.cloud_loading_sign_in
			2 -> R.string.cloud_loading_list
			3 -> R.string.cloud_loading_library
			4, 5 -> R.string.cloud_loading_plan
			else -> R.string.cloud_loading_finish
		})
		val expected = progress?.expected
		binding.loadingTextView.text = if(progress != null && expected != null && expected > 1 && progress.pages in 1..expected)
			getString(R.string.cloud_loading_pages, text, progress.pages, expected)
		else
			text
	}

	private fun openSignIn() =
		signIn.launch(Intent(this, PsnLoginActivity::class.java))

	private fun showMenu()
	{
		val menu = PopupMenu(this, binding.moreButton)
		menu.menu.add(0, 0, 0, R.string.cloud_refresh)
		menu.menu.add(0, 1, 1, R.string.cloud_sign_out)
		menu.setOnMenuItemClickListener {
			if(it.itemId == 0)
				viewModel.load(refresh = true)
			else
				MaterialAlertDialogBuilder(this)
					.setMessage(R.string.alert_message_psn_sign_out)
					.setPositiveButton(R.string.action_psn_sign_out) { _, _ ->
						PsnSignIn.signOut(this)
						viewModel.signOut()
					}
					.setNegativeButton(android.R.string.cancel) { _, _ -> }
					.show()
			true
		}
		menu.show()
	}

	private fun choose(game: CloudGame)
	{
		val dialog = MaterialAlertDialogBuilder(this)
			.setTitle(game.name)
			.setNegativeButton(android.R.string.cancel) { _, _ -> }
		if(game.owned)
			dialog.setMessage(R.string.cloud_play_message)
				.setPositiveButton(R.string.cloud_play) { _, _ -> play(game) }
		else
			dialog.setMessage(R.string.cloud_add_message)
				.setPositiveButton(R.string.cloud_open_store) { _, _ -> openStore(game) }
		dialog.show()
	}

	private fun play(game: CloudGame)
	{
		if(CloudLibrary.isOpen)
		{
			startStream(game)
			return
		}
		lifecycleScope.launch {
			try
			{
				CloudAccount.get(this@CloudGamesActivity).open()
				startStream(game)
			}
			catch(e: CloudSignInExpiredException) { viewModel.load(refresh = false) }
			catch(e: IOException) { Toast.makeText(this@CloudGamesActivity, R.string.cloud_play_offline, Toast.LENGTH_LONG).show() }
		}
	}

	private fun startStream(game: CloudGame)
	{
		val preferences = Preferences(this)
		startActivity(Intent(this, StreamActivity::class.java)
			.putExtra(StreamActivity.EXTRA_CONNECT_INFO,
				ConnectInfo.cloud(game.productId, preferences.remoteVideoProfile, preferences.hapticsRumblePercent))
			.putExtra(StreamActivity.EXTRA_CONSOLE_NAME, game.name))
	}

	private fun openStore(game: CloudGame)
	{
		try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(STORE_URL + game.productId))) }
		catch(e: ActivityNotFoundException) { }
	}

	private inner class Adapter: ListAdapter<CloudGame, Adapter.ViewHolder>(object: DiffUtil.ItemCallback<CloudGame>()
	{
		override fun areItemsTheSame(oldItem: CloudGame, newItem: CloudGame) = oldItem.productId == newItem.productId
		override fun areContentsTheSame(oldItem: CloudGame, newItem: CloudGame) = oldItem == newItem
	})
	{
		inner class ViewHolder(val binding: ItemCloudGameBinding): RecyclerView.ViewHolder(binding.root)

		override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
			ViewHolder(ItemCloudGameBinding.inflate(LayoutInflater.from(parent.context), parent, false))

		override fun onBindViewHolder(holder: ViewHolder, position: Int)
		{
			val game = getItem(position)
			holder.binding.nameTextView.text = game.name
			covers.load(game.coverUrl, holder.binding.coverImageView)
			holder.binding.root.setOnClickListener { choose(game) }
		}
	}
}
