// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include "account.hpp"
#include "log.hpp"

#include <mutex>
#include <utility>

namespace platform = libchiaking::platform;
namespace users = libchiaking::users;

CloudAccount::CloudAccount(std::vector<std::byte> certificates, std::string storage_dir)
	: http_(stock_.http(), std::move(certificates)),
	factory_(platform::PlatformProviders{
		.threading = &stock_.threading(), .clock = &stock_.clock(), .wall_clock = &stock_.wall_clock(),
		.random = &stock_.random(), .network = &stock_.network(), .crypto = &stock_.crypto(), .http = &http_,
		.websocket = &stock_.websocket(), .diagnostics = &stock_.log()}),
	credentials_(stock_.threading()), consoles_(stock_.threading()), records_(std::move(storage_dir)) {}

CloudAccount::SignIn CloudAccount::sign_in(const users::Npsso &npsso, const users::DeviceId &device, const std::string &correlation_id)
{
	auto opened = libchiaking::ChiakiNg::open(factory_, {credentials_, consoles_, datacenters_, nullptr, records_});
	if(!opened)
		return SignIn::failed;
	library_.emplace(std::move(opened.value()));
	auto user = library_->users().sign_in(npsso, device, correlation_id);
	log_drain(stock_);
	if(!user)
	{
		const auto &error = user.error();
		log_line('E', "cloud: sign-in failed (%.*s, HTTP %d)", static_cast<int>(error.name().size()), error.name().data(), error.http_status());
		// PSN answers an NPSSO it no longer accepts with a redirect to its sign-in page: malformed
		using Kind = users::SignInErrorKind;
		return error.kind() == Kind::rejected || error.kind() == Kind::malformed ? SignIn::refused : SignIn::failed;
	}
	player_ = std::move(user.value());
	return SignIn::ok;
}

bool CloudAccount::remember(libchiaking::consoles::SavedConsole console, libchiaking::consoles::SavedPairing pairing)
{
	return consoles_.save(std::move(console)) && consoles_.save(std::move(pairing)) && library_->consoles().remember_saved();
}

static std::mutex current_mutex;
static std::shared_ptr<CloudAccount> current_account;

std::shared_ptr<CloudAccount> CloudAccount::current()
{
	const std::lock_guard lock(current_mutex);
	return current_account;
}

void CloudAccount::set_current(std::shared_ptr<CloudAccount> account)
{
	const std::lock_guard lock(current_mutex);
	current_account.swap(account);
}
