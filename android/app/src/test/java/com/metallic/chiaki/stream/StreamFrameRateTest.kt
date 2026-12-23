// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamFrameRateTest
{
	private fun best(fps: Int, vararg rates: Float) = StreamFrameRate.best(fps, rates.toList())

	@Test fun fastestMultiple() = assertEquals(120f, best(60, 60f, 90f, 120f), 0f)
	@Test fun notAnUnevenRate() = assertEquals(60f, best(60, 60f, 90f, 144f), 0f)
	@Test fun almostExactRates() = assertEquals(119.88f, best(60, 59.94f, 119.88f), 0f)
	@Test fun thirtyFps() = assertEquals(90f, best(30, 60f, 90f), 0f)
	@Test fun noneFits() = assertEquals(60f, best(60, 50f), 0f)
	@Test fun noneKnown() = assertEquals(60f, best(60), 0f)
}
