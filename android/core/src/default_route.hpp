// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <libchiaking/platform/platform.hpp>

/// The network with only the interface Android routes to the internet through. A phone often has several
/// (Wi-Fi, mobile data, a VPN), and the core offers the console the address of the first one it finds.
class DefaultRouteNetwork final : public libchiaking::platform::NetworkProvider, private libchiaking::platform::InterfacesProvider
{
public:
	explicit DefaultRouteNetwork(NetworkProvider &network) : network_(network) {}

	libchiaking::platform::SocketProvider &sockets() noexcept override { return network_.sockets(); }
	libchiaking::platform::PollerProvider &pollers() noexcept override { return network_.pollers(); }
	libchiaking::platform::DnsProvider &dns() noexcept override { return network_.dns(); }
	libchiaking::platform::InterfacesProvider &interfaces() noexcept override { return *this; }
	libchiaking::platform::NetworkCapabilities capabilities() const noexcept override { return network_.capabilities(); }

private:
	[[nodiscard]] auto enumerate()
		-> libchiaking::Expected<std::vector<libchiaking::platform::InterfaceInfo>, libchiaking::platform::NetError> override;

	NetworkProvider &network_;
};
