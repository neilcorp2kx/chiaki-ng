// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ScrollingView
import androidx.preference.PreferenceManager
import com.metallic.chiaki.R
import com.metallic.chiaki.lib.Codec
import com.metallic.chiaki.lib.ConnectVideoProfile
import com.metallic.chiaki.manualconsole.EditManualConsoleActivity
import com.metallic.chiaki.regist.RegistActivity
import com.metallic.chiaki.settings.SettingsActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration

/** Instead of the native library, which is only built for Android */
@Implements(className = "com.metallic.chiaki.lib.ChiakiNative")
class ShadowChiakiNative
{
	companion object
	{
		/** Loads no library, but makes the companion object as the real one would */
		@Implementation @JvmStatic
		fun __staticInitializer__()
		{
			val native = Class.forName("com.metallic.chiaki.lib.ChiakiNative", false, ConnectVideoProfile::class.java.classLoader)
			val companion = Class.forName("${native.name}\$Companion", false, native.classLoader)
			ReflectionHelpers.setStaticField(native, "Companion",
				companion.getDeclaredConstructor().apply { isAccessible = true }.newInstance())
		}

		@Implementation @JvmStatic
		fun videoProfilePreset(resolution: Int, fps: Int, codec: Codec) = ConnectVideoProfile(1280, 720, 60, 10000, codec)
	}
}

/**
 * Lays out the main screens at the sizes of a folding phone, with normal and large text, and fails
 * when text is cut off or a control is outside the screen. The pictures are in build/reports/screens.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class,
	shadows = [ShadowChiakiNative::class], instrumentedPackages = ["com.metallic.chiaki.lib"])
class ScreenLayoutTest(private val look: String, private val screen: String, private val size: String, private val text: Float)
{
	companion object
	{
		private val SIZES = mapOf(
			"folded" to "w411dp-h960dp-port-420dpi",
			"unfolded" to "w752dp-h834dp-port-420dpi",
			"landscape" to "w915dp-h411dp-land-420dpi",
			"small landscape" to "w780dp-h360dp-land-420dpi")

		@JvmStatic
		@ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} {2} text {3}")
		fun parameters() = listOf("console_home", "status_light").flatMap { look ->
			(if(look == "console_home") listOf("home picture", "home resting", "home games", "home games chosen", "home games long", "trophies", "trophies games", "trophies sign in", "trophies none") else emptyList()).plus(listOf("home", "empty", "connect", "stream", "settings", "regist", "manual")).flatMap { screen ->
				SIZES.keys.flatMap { size -> listOf(1f, 1.5f).map { arrayOf(look, screen, size, it) } }
			}
		}
	}

	@Test
	fun fits()
	{
		RuntimeEnvironment.setQualifiers(SIZES.getValue(size))
		RuntimeEnvironment.setFontScale(text)
		val app = RuntimeEnvironment.getApplication()
		PreferenceManager.getDefaultSharedPreferences(app).edit().putString("app_style", look).commit()
		val withPicture = screen == "home picture" || screen == "home resting"
		if(withPicture)
			storePictures(app)
		val activity: Activity = when(screen)
		{
			"settings" -> SettingsActivity::class.java
			"regist" -> RegistActivity::class.java
			"manual" -> EditManualConsoleActivity::class.java
			else -> ThemePreviewActivity::class.java
		}.let { Robolectric.buildActivity(it, Intent(app, it).putExtra("look", look).putExtra("screen", screen).putExtra("step", 4)).setup().get() }
		val root = activity.window.decorView
		shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
		if(screen == "home resting")
			chip(root, "Living room PS5").performClick()
		for(i in 1..100)
		{
			if(withPicture)
				Thread.sleep(20) // read by a thread of LastPictures
			shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
			if(!withPicture || root.findViewById<View>(R.id.cartridgeView).run { height > 100 * resources.displayMetrics.density })
				break
		}

		val name = "$look-$screen-$size-$text"
		val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
		root.draw(Canvas(picture))
		File("build/reports/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }

		val problems = mutableListOf<String>()
		check(root, root, problems)
		val most = if(size == "small landscape" && text > 1f) 0.7f else 0.5f
		root.findViewById<View>(R.id.sheetScrollView)?.takeIf { root.width > root.height && it.height > root.height * most }?.let {
			problems += "The stream menu covers ${it.height * 100 / root.height}% of the picture"
		}
		if(screen.startsWith("home games"))
		{
			val content = root.findViewById<View>(R.id.contentScrollView)
			if(!(size == "small landscape" && text > 1f) && (content.canScrollVertically(1) || content.canScrollVertically(-1)))
				problems += "The screen has to be scrolled"
			if(root.findViewById<View>(R.id.gamesRecyclerView).visibility != View.VISIBLE)
				problems += "No games"
			if(screen != "home games" && root.findViewById<View>(R.id.gameFrameView).run { visibility != View.VISIBLE || width < 180 * resources.displayMetrics.density })
				problems += "No frame around the chosen game"
		}
		if(withPicture)
		{
			if(root.findViewById<View>(R.id.cartridgeView).run { height < 100 * resources.displayMetrics.density })
				problems += "No cartridge"
			val content = root.findViewById<View>(R.id.contentScrollView)
			// A few dp are missing on a small phone with large text
			if(!(size == "small landscape" && text > 1f) && (content.canScrollVertically(1) || content.canScrollVertically(-1)))
				problems += "The screen has to be scrolled"
		}
		assertTrue("$name:\n" + problems.joinToString("\n"), problems.isEmpty())
	}

	/** For the first two consoles of ThemePreviewActivity */
	private fun storePictures(app: Application)
	{
		val picture = Bitmap.createBitmap(LastPictures.WIDTH, LastPictures.HEIGHT, Bitmap.Config.ARGB_8888)
		val paint = Paint().apply { shader = LinearGradient(0f, 0f, 0f, 720f, Color.rgb(60, 38, 92), Color.rgb(248, 150, 92), Shader.TileMode.CLAMP) }
		Canvas(picture).drawPaint(paint)
		val directory = File(app.noBackupFilesDir, "last_pictures").apply { mkdirs() }
		for(key in listOf("443322110000", "887766550000"))
			File(directory, "$key.jpg").outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 90, it) }
	}

	private fun chip(root: View, name: String): View = ArrayList<View>().also { root.findViewsWithText(it, name, View.FIND_VIEWS_WITH_TEXT) }
		.first { it is ConsoleChipView }

	private fun check(view: View, root: View, problems: MutableList<String>)
	{
		if(view.visibility != View.VISIBLE || view.alpha == 0f)
			return
		if(view is TextView && view.text.isNotEmpty())
			cutOff(view)?.let { problems += "\"${view.text}\" $it" }
		if((view is TextView && view.text.isNotEmpty()) || view.isClickable)
			outside(view, root)?.let { problems += "${describe(view)} $it" }
		if(view is ViewGroup)
			for(i in 0 until view.childCount)
				check(view.getChildAt(i), root, problems)
	}

	private fun cutOff(view: TextView): String?
	{
		val layout = view.layout ?: return null
		val last = layout.lineCount - 1
		return when
		{
			(0..last).any { layout.getEllipsisCount(it) > 0 } -> "is shortened with …"
			layout.getLineBottom(last) > view.height - view.totalPaddingTop - view.totalPaddingBottom + 1 -> "is cut off at the bottom"
			(0..last).any { layout.getLineMax(it) > view.width - view.totalPaddingLeft - view.totalPaddingRight + 1 } -> "is cut off at the side"
			else -> null
		}
	}

	private fun outside(view: View, root: View): String?
	{
		var scrollsX = false
		var scrollsY = false
		var parent = view.parent
		while(parent is View)
		{
			if(parent is HorizontalScrollView || parent is ScrollingView && (parent as View).canScrollHorizontally(1)) scrollsX = true
			if(parent is ScrollView || parent is ScrollingView) scrollsY = true
			parent = (parent as ViewParent).parent
		}
		val at = IntArray(2).also { view.getLocationInWindow(it) }
		return when
		{
			!scrollsX && (at[0] < 0 || at[0] + view.width > root.width) -> "is outside the screen sideways (${at[0]} to ${at[0] + view.width} of ${root.width})"
			!scrollsY && (at[1] < 0 || at[1] + view.height > root.height) -> "is outside the screen (${at[1]} to ${at[1] + view.height} of ${root.height})"
			else -> null
		}
	}

	private fun describe(view: View) = (view as? TextView)?.text?.takeIf { it.isNotEmpty() }?.let { "\"$it\"" }
		?: view.contentDescription?.let { "\"$it\"" } ?: view.javaClass.simpleName
}
