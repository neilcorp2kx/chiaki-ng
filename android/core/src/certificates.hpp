// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <libchiaking/platform/default_factory.hpp>
#include <libchiaking/platform/platform.hpp>

#include <cstddef>
#include <fstream>
#include <iterator>
#include <memory>
#include <span>
#include <string>
#include <utility>
#include <vector>

/// The certificates file, empty if it cannot be read
inline std::vector<std::byte> read_file(const std::string &path)
{
	std::ifstream file(path, std::ios::binary);
	const std::string text{std::istreambuf_iterator<char>(file), {}};
	const auto bytes = std::as_bytes(std::span{text});
	return {bytes.begin(), bytes.end()};
}

/// The request, trusting the certificates instead of the system's
template <class Request>
Request trusting_certificates(const Request &request, const std::vector<std::byte> &pem)
{
	using enum libchiaking::platform::TlsTrustMode;
	auto copy = request.clone();
	if(copy.tls_configuration.trust_mode == system)
	{
		copy.tls_configuration.trust_mode = custom_ca_pem;
		copy.tls_configuration.custom_ca_pem = pem;
	}
	return copy;
}

/// Web requests that trust the certificates in a PEM file made from Android's store, which libcurl
/// and OpenSSL do not know. SSL_CERT_FILE does not help: OpenSSL ignores it in apps, as Android
/// starts them with AT_SECURE set.
class HttpWithCertificates final : public libchiaking::platform::HttpProvider
{
public:
	HttpWithCertificates(HttpProvider &http, std::vector<std::byte> pem) : http_(http), pem_(std::move(pem)) {}

	[[nodiscard]] auto perform(const libchiaking::platform::HttpRequest &request, const libchiaking::platform::StopToken &stop)
		-> libchiaking::Expected<libchiaking::platform::HttpResponse, libchiaking::platform::HttpError> override
	{
		return http_.perform(trusting(request), stop);
	}
	[[nodiscard]] auto start(const libchiaking::platform::HttpRequest &request, const libchiaking::platform::StopToken &stop)
		-> libchiaking::platform::PendingHttpResponse override
	{
		return http_.start(trusting(request), stop);
	}

private:
	auto trusting(const libchiaking::platform::HttpRequest &request) const -> libchiaking::platform::HttpRequest { return trusting_certificates(request, pem_); }

	HttpProvider &http_;
	const std::vector<std::byte> pem_;
};

/// The same for web sockets
class WebSocketWithCertificates final : public libchiaking::platform::WebSocketProvider
{
public:
	WebSocketWithCertificates(WebSocketProvider &websocket, std::vector<std::byte> pem) : websocket_(websocket), pem_(std::move(pem)) {}

	[[nodiscard]] auto connect(const libchiaking::platform::WebSocketRequest &request, const libchiaking::platform::StopToken &stop)
		-> libchiaking::Expected<std::unique_ptr<libchiaking::platform::WebSocketConnection>, libchiaking::platform::WebSocketFailure> override
	{
		return websocket_.connect(trusting_certificates(request, pem_), stop);
	}

private:
	WebSocketProvider &websocket_;
	const std::vector<std::byte> pem_;
};
