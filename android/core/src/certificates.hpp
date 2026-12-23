// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <libchiaking/platform/default_factory.hpp>
#include <libchiaking/platform/platform.hpp>

#include <cstddef>
#include <utility>
#include <vector>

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
	auto trusting(const libchiaking::platform::HttpRequest &request) const -> libchiaking::platform::HttpRequest
	{
		using enum libchiaking::platform::TlsTrustMode;
		auto copy = request.clone();
		if(copy.tls_configuration.trust_mode == system)
		{
			copy.tls_configuration.trust_mode = custom_ca_pem;
			copy.tls_configuration.custom_ca_pem = pem_;
		}
		return copy;
	}

	HttpProvider &http_;
	const std::vector<std::byte> pem_;
};
