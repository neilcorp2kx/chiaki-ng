// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.session

import android.app.Application
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.view.KeyEvent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.lib.ControllerState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowSensor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StreamInputTest
{
	private val app = RuntimeEnvironment.getApplication()
	private val sensors = shadowOf(app.getSystemService(Context.SENSOR_SERVICE) as SensorManager)
	private val sent = mutableListOf<ControllerState>()

	private fun start(vararg types: Int): StreamInput
	{
		types.forEach { sensors.addSensor(ShadowSensor.newInstance(it)) }
		val input = StreamInput(app, Preferences(app))
		input.controllerStateChangedCallback = { sent += it }
		val owner = object: LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }
		input.observe(owner)
		owner.lifecycle.currentState = Lifecycle.State.RESUMED
		return input
	}

	private fun report(type: Int, vararg values: Float) = sensors.sendSensorEventToListeners(
		SensorEventBuilder.newBuilder().setSensor(ShadowSensor.newInstance(type)).setValues(values).build())

	@Test
	fun oneStateForAllMotionSensors()
	{
		start(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE, Sensor.TYPE_ROTATION_VECTOR)
		repeat(10) {
			report(Sensor.TYPE_ACCELEROMETER, 0f, SensorManager.GRAVITY_EARTH * it, 0f)
			report(Sensor.TYPE_ROTATION_VECTOR, 0f, 0f, 0f, 1f)
			report(Sensor.TYPE_GYROSCOPE, 0f, it.toFloat(), 0f)
		}
		assertEquals(10, sent.size)
		assertEquals(9f, sent.last().accelX, 0.001f)
		assertEquals(9f, sent.last().gyroX, 0.001f)
	}

	@Test
	fun motionWithoutGyroscope()
	{
		start(Sensor.TYPE_ACCELEROMETER)
		repeat(3) { report(Sensor.TYPE_ACCELEROMETER, 0f, 1f, 0f) }
		assertEquals(3, sent.size)
	}

	@Test
	fun buttonsAndTriggersAtOnce()
	{
		val input = start(Sensor.TYPE_GYROSCOPE)
		for(key in listOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2))
			input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
		assertEquals(3, sent.size)
		assertEquals(ControllerState.BUTTON_CROSS, sent.last().buttons)
		assertEquals(UByte.MAX_VALUE, sent.last().l2State)
		assertEquals(UByte.MAX_VALUE, sent.last().r2State)
	}
}
