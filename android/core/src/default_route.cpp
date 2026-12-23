// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include "default_route.hpp"
#include "log.hpp"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>

#include <algorithm>
#include <optional>
#include <string>
#include <vector>

namespace platform = libchiaking::platform;

/// The phone's IPv4 address for the internet. Connecting a datagram socket only looks up the route; nothing is sent.
static std::optional<std::string> default_route_address()
{
	const int fd = socket(AF_INET, SOCK_DGRAM | SOCK_CLOEXEC, 0);
	if(fd < 0)
		return std::nullopt;
	sockaddr_in address{};
	address.sin_family = AF_INET;
	address.sin_port = htons(53);
	inet_pton(AF_INET, "8.8.8.8", &address.sin_addr);
	socklen_t size = sizeof(address);
	char text[INET_ADDRSTRLEN];
	const bool found = connect(fd, reinterpret_cast<const sockaddr *>(&address), sizeof(address)) == 0
		&& getsockname(fd, reinterpret_cast<sockaddr *>(&address), &size) == 0
		&& inet_ntop(AF_INET, &address.sin_addr, text, sizeof(text));
	close(fd);
	return found ? std::optional<std::string>{text} : std::nullopt;
}

auto DefaultRouteNetwork::enumerate() -> libchiaking::Expected<std::vector<platform::InterfaceInfo>, platform::NetError>
{
	auto all = network_.interfaces().enumerate();
	const auto wanted = default_route_address();
	if(!all || !wanted)
		return all;
	auto &interfaces = all.value();
	const auto chosen = std::ranges::find_if(interfaces, [&](const auto &info) { return platform::to_string(info.address) == *wanted; });
	if(chosen == interfaces.end())
		return all;
	log_line('I', "network: using %s of %zu interface addresses", chosen->name.c_str(), interfaces.size());
	auto info = *chosen;
	info.lan_adapter = true; // mobile data and VPNs are not, but it is the one that works
	return std::vector{std::move(info)};
}
