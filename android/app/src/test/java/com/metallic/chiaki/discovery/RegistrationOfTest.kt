// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.discovery

import com.metallic.chiaki.common.MacAddress
import com.metallic.chiaki.common.RegisteredHost
import com.metallic.chiaki.lib.DiscoveryHost
import com.metallic.chiaki.lib.Target
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class RegistrationOfTest
{
	private fun registered(mac: String, name: String) = RegisteredHost(
		target = Target.PS5_1, apSsid = null, apBssid = null, apKey = null, apName = null,
		serverMac = MacAddress(mac), serverNickname = name, rpRegistKey = ByteArray(0x10), rpKeyType = 2, rpKey = ByteArray(0x10))

	private fun discovered(id: String?, name: String?) = DiscoveryHost(
		DiscoveryHost.State.READY, 9302U, "192.0.2.1", null, "00030010", name, "PS5", id, null, null)

	private val living = registered("aa:bb:cc:dd:ee:01", "Living room")
	private val bedroom = registered("aa:bb:cc:dd:ee:02", "Bedroom")
	private val hosts = listOf(living, bedroom)

	@Test
	fun matchesByMac()
	{
		assertSame(bedroom, hosts.registrationOf(discovered("AABBCCDDEE02", "Bedroom")))
		assertSame(bedroom, hosts.registrationOf(discovered("AABBCCDDEE02", "Renamed")))
	}

	@Test
	fun neverMatchesByNameAlone()
	{
		assertNull(hosts.registrationOf(discovered("112233445566", "Living room")))
		assertNull(hosts.registrationOf(discovered(null, "Living room")))
		assertNull(hosts.registrationOf(discovered("nonsense", "Living room")))
	}
}
