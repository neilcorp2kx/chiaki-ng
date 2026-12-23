// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <libchiaking/play.hpp>

class NoDatacenters final : public libchiaking::play::DatacenterStore
{
public:
	auto load(libchiaking::catalog::ServiceGeneration)
		-> libchiaking::Expected<std::vector<libchiaking::play::DatacenterMeasurement>, Error> override
	{
		return std::vector<libchiaking::play::DatacenterMeasurement>{};
	}
	auto save(libchiaking::catalog::ServiceGeneration, std::span<const libchiaking::play::DatacenterMeasurement>)
		-> libchiaking::Expected<void, Error> override
	{
		return {};
	}
};
