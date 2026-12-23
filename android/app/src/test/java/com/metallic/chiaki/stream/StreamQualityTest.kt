// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.stream

import com.metallic.chiaki.stream.StreamQuality.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamQualityTest
{
	private val quality = StreamQuality(60)
	private fun add(count: Int, fps: Double = 59.0, loss: Double = 0.0, delay: Double = 11.0) =
		repeat(count) { quality.add(StreamQuality.Sample(fps, loss, delay)) }

	@Test
	fun start_isMeasuring()
	{
		add(2)
		assertEquals(Verdict.MEASURING, quality.verdict)
	}

	@Test
	fun normalHomeStream_isSmooth()
	{
		add(20)
		assertEquals(Verdict.SMOOTH, quality.verdict)
	}

	@Test
	fun singleSpike_staysSmooth()
	{
		add(20)
		add(1, fps = 30.0, loss = 0.1, delay = 184.0)
		assertEquals(Verdict.SMOOTH, quality.verdict)
	}

	@Test
	fun lostPackets_areChoppy_andRecover()
	{
		add(20)
		add(2, loss = 0.05)
		assertEquals(Verdict.CHOPPY, quality.verdict)
		add(5)
		assertEquals(Verdict.SMOOTH, quality.verdict)
	}

	@Test
	fun lastingDelay_isDelayed()
	{
		add(10, delay = 140.0)
		assertEquals(Verdict.DELAYED, quality.verdict)
	}

	@Test
	fun unmeasuredDelay_isLeftOut()
	{
		add(5, delay = 0.0)
		assertEquals(Verdict.SMOOTH, quality.verdict)
		assertEquals(emptyList<Float>(), quality.delays)
	}

	@Test
	fun keepsOneMinute()
	{
		add(90)
		assertEquals(60, quality.delays.size)
	}
}
