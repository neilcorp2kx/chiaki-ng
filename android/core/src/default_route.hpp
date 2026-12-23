// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <libchiaking/platform/net/default.hpp>
#include <libchiaking/platform/platform.hpp>

/// The network with only the interface Android routes to the internet through. A phone often has several
/// (Wi-Fi, mobile data, a VPN), and the core offers the console the address of the first one it finds.
/// It makes its own sockets: the core refuses one that belongs to another network than the one it was given.
class DefaultRouteNetwork final : public libchiaking::platform::NetworkProvider, private libchiaking::platform::InterfacesProvider
{
public:
	DefaultRouteNetwork(NetworkProvider &network, const libchiaking::platform::ClockProvider &clock)
		: network_(network), sockets_(*this), pollers_(*this, clock) {}
	DefaultRouteNetwork(const DefaultRouteNetwork &) = delete;
	DefaultRouteNetwork &operator=(const DefaultRouteNetwork &) = delete;

	libchiaking::platform::SocketProvider &sockets() noexcept override { return sockets_; }
	libchiaking::platform::PollerProvider &pollers() noexcept override { return pollers_; }
	libchiaking::platform::DnsProvider &dns() noexcept override { return network_.dns(); }
	libchiaking::platform::InterfacesProvider &interfaces() noexcept override { return *this; }
	libchiaking::platform::NetworkCapabilities capabilities() const noexcept override { return network_.capabilities(); }

private:
	[[nodiscard]] auto enumerate()
		-> libchiaking::Expected<std::vector<libchiaking::platform::InterfaceInfo>, libchiaking::platform::NetError> override;

	NetworkProvider &network_;
	libchiaking::platform::DefaultSocketProvider sockets_;
	libchiaking::platform::DefaultPollerProvider pollers_;
};
