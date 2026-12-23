// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.content.Context
import androidx.annotation.StringRes
import com.metallic.chiaki.R

/**
 * Groups the session's status messages (StreamSession.status) into a few connection steps.
 * The status text comes from the native session (chiaki-jni.c) and StreamActivity.
 */
class ConnectProgress(context: Context, val psn: Boolean, val cloud: Boolean = false)
{
	class Step(@StringRes val active: Int, @StringRes val done: Int)

	val steps = if(cloud)
		listOf(
			Step(R.string.connect_step_cloud_check, R.string.connect_step_cloud_check_done),
			Step(R.string.connect_step_cloud_server, R.string.connect_step_cloud_server_done),
			Step(R.string.connect_step_cloud_connect, R.string.connect_step_cloud_connect_done),
			Step(R.string.connect_step_picture, R.string.connect_step_picture_done))
	else if(psn)
		listOf(
			Step(R.string.connect_step_psn_sign_in, R.string.connect_step_psn_sign_in_done),
			Step(R.string.connect_step_psn_session, R.string.connect_step_psn_session_done),
			Step(R.string.connect_step_psn_ask, R.string.connect_step_psn_ask_done),
			Step(R.string.connect_step_psn_connect, R.string.connect_step_psn_connect_done),
			Step(R.string.connect_step_picture, R.string.connect_step_picture_done))
	else
		listOf(
			Step(R.string.connect_step_lan_find, R.string.connect_step_lan_find_done),
			Step(R.string.connect_step_lan_session, R.string.connect_step_lan_session_done),
			Step(R.string.connect_step_picture, R.string.connect_step_picture_done))

	/** Start of a status message, its step, and whether the message adds detail to the step's own name */
	private class Rule(val prefix: String, val step: Int, val detail: Boolean)

	private val rules = if(cloud)
		listOf(
			Rule("Checking the game", 0, false),
			Rule("Checking your games", 0, true),
			Rule("Asking for a server", 1, true),
			Rule("Finding the nearest server", 1, true),
			Rule("Waiting for a server", 1, true),
			Rule("Moving your saved data", 1, true),
			Rule("Connecting to the server", 2, false),
			Rule("Measuring the network", 3, true),
			Rule("Starting the video stream", 3, true),
			Rule("Waiting for the first picture", 3, true))
	else if(psn)
		listOf(
			Rule(context.getString(R.string.status_connecting_psn).trimEnd('…'), 0, false),
			Rule("Checking the network", 1, true),
			Rule("Creating a PSN session", 1, true),
			Rule("Asking the console", 2, false),
			Rule("Connecting to the console through PSN", 3, false),
			Rule("Registering", 3, true),
			Rule("Registered", 3, true),
			Rule("Requesting a Remote Play session", 3, true),
			Rule("The console accepted", 3, true),
			Rule("Opening the data connection", 3, true),
			Rule("Measuring the network", 4, true),
			Rule("Starting the video stream", 4, true),
			Rule("Waiting for the first picture", 4, true))
	else
		listOf(
			Rule(context.getString(R.string.status_connecting_lan).trimEnd('…'), 0, false),
			Rule("Registering", 1, true),
			Rule("Registered", 1, true),
			Rule("Requesting a Remote Play session", 1, true),
			Rule("The console accepted", 1, true),
			Rule("Measuring the network", 2, true),
			Rule("Starting the video stream", 2, true),
			Rule("Waiting for the first picture", 2, true))

	var current = 0
		private set

	/** More about the current step, if the status says more than the step's name */
	var detail: String? = null
		private set

	/** The furthest step so far. A second try starts over, but the screen does not go backwards. */
	var reached = 0
		private set

	private val retryStatus = context.getString(R.string.status_psn_retry)

	/** This is the second try, after the first one did not get through */
	var secondTry = false
		private set

	fun reset()
	{
		current = 0
		reached = 0
		secondTry = false
		detail = null
	}

	fun update(status: String?)
	{
		if(status.isNullOrBlank())
			return
		if(status == retryStatus)
			secondTry = true
		val lines = status.lines().map { it.trim() }.filter { it.isNotEmpty() }
		val rule = rules.firstOrNull { status.startsWith(it.prefix) }
		if(rule == null)
		{
			// For example the PSN retry message: same step, say what is happening
			detail = lines.joinToString(" ")
			return
		}
		current = rule.step
		reached = maxOf(reached, current)
		detail = if(rule.detail) lines.joinToString(" ") else lines.drop(1).joinToString(" ").ifEmpty { null }
	}

	/** 0 to 1, the current step counted as half done */
	val fraction get() = (current + 0.5f) / steps.size

	/** Like fraction, for the furthest step so far */
	val reachedFraction get() = (reached + 0.5f) / steps.size

	/** 0 at the first step to 1 at the last */
	val clarity get() = reached.toFloat() / (steps.size - 1)
}
