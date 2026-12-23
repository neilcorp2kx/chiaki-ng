// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.stream

import com.metallic.chiaki.looks.StreamLook

/** Sums up the stream's numbers, one sample per second, in a word for the stream menu */
class StreamQuality(private val maxFps: Int)
{
	enum class Verdict { MEASURING, SMOOTH, DELAYED, CHOPPY }

	class Sample(val fps: Double, val packetLoss: Double, val delayMs: Double)

	private val samples = ArrayDeque<Sample>()

	val latest: Sample? get() = samples.lastOrNull()

	/** Network delay of the last minute, oldest first */
	val delays: List<Float> get() = samples.filter { it.delayMs > 0.0 }.map { it.delayMs.toFloat() }

	fun clear() = samples.clear()

	fun add(sample: Sample)
	{
		samples.addLast(sample)
		while(samples.size > SECONDS)
			samples.removeFirst()
	}

	/** Looks at several seconds, so that a single spike does not change the word */
	val verdict: Verdict get()
	{
		if(samples.size < 3)
			return Verdict.MEASURING
		if(samples.takeLast(5).count { StreamLook.struggling(it.packetLoss, it.fps, maxFps) } >= 2)
			return Verdict.CHOPPY
		val recent = samples.takeLast(10).map { it.delayMs }.filter { it > 0.0 }.sorted()
		if(recent.isNotEmpty() && recent[recent.size / 2] > DELAYED_MS)
			return Verdict.DELAYED
		return Verdict.SMOOTH
	}

	companion object
	{
		const val SECONDS = 60
		/** At home it is typically 10 to 50 ms; above this, button presses feel late */
		const val DELAYED_MS = 100.0
	}
}
