// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import com.metallic.chiaki.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** A split screen or a small window can be lower than the row of consoles leaves room for */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class,
	shadows = [ShadowChiakiNative::class], instrumentedPackages = ["com.metallic.chiaki.lib"])
class ShortWindowTest
{
	private fun cartridgeIn(size: String): View
	{
		RuntimeEnvironment.setQualifiers(size)
		val app = RuntimeEnvironment.getApplication()
		val activity = Robolectric.buildActivity(ThemePreviewActivity::class.java,
			Intent(app, ThemePreviewActivity::class.java).putExtra("look", "console_home").putExtra("screen", "home")).setup().get()
		shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
		return activity.window.decorView.findViewById(R.id.pictureLayout)
	}

	@Test
	fun leavesOutTheCartridgeWithoutRoom() = assertEquals(View.GONE, cartridgeIn("w700dp-h180dp-land-420dpi").visibility)

	@Test
	fun showsTheCartridgeInLandscape()
	{
		val cartridge = cartridgeIn("w915dp-h411dp-land-420dpi")
		assertEquals(View.VISIBLE, cartridge.visibility)
		assertTrue(cartridge.width > 0)
	}
}
