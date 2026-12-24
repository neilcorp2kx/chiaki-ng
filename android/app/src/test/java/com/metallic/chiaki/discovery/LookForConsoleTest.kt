// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.discovery

import com.metallic.chiaki.common.MacAddress
import com.metallic.chiaki.common.RegisteredHost
import com.metallic.chiaki.lib.DiscoveryHost
import com.metallic.chiaki.lib.Target
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class LookForConsoleTest
{
	private val registration = RegisteredHost(
		target = Target.PS5_1, apSsid = null, apBssid = null, apKey = null, apName = null,
		serverMac = MacAddress("aa:bb:cc:dd:ee:01"), serverNickname = "Living room", rpRegistKey = ByteArray(0x10), rpKeyType = 2, rpKey = ByteArray(0x10))

	private fun found(id: String?, address: String? = "192.0.2.1") = DiscoveryHost(
		DiscoveryHost.State.STANDBY, 9302U, address, null, "00030010", "Living room", "PS5", id, null, null)

	private val console = found("AABBCCDDEE01")

	@Test
	fun findsAConsoleThatAnswersLater() = runBlocking {
		val hosts = MutableStateFlow<List<DiscoveryHost>>(emptyList())
		launch { delay(50); hosts.value = listOf(found("112233445566"), console) }
		assertSame(console, hosts.firstOf(registration, 5_000))
	}

	@Test
	fun usesWhatIsAlreadyFoundWithoutWaiting() = runBlocking {
		assertSame(console, MutableStateFlow(listOf(console)).firstOf(registration, -10_000))
	}

	@Test
	fun givesUpWhenItDoesNotAnswer() = runBlocking {
		assertNull(MutableStateFlow(emptyList<DiscoveryHost>()).firstOf(registration, 50))
	}

	@Test
	fun ignoresOtherConsolesAndAnswersWithoutAnAddress() = runBlocking {
		val others = listOf(found("112233445566"), found(null), found("AABBCCDDEE01", address = null))
		assertNull(MutableStateFlow(others).firstOf(registration, 50))
	}
}
