// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include "certificates.hpp"
#include "no_datacenters.hpp"

#include <libchiaking/catalog.hpp>
#include <libchiaking/chiaki_ng.hpp>
#include <libchiaking/platform/default.hpp>
#include <libchiaking/platform/storage/default.hpp>
#include <libchiaking/testing/in_memory_console_store.hpp>
#include <libchiaking/testing/in_memory_credential_store.hpp>
#include <libchiaking/users.hpp>

#include <cstddef>
#include <memory>
#include <optional>
#include <string>
#include <vector>

/// The PSN account that streams from the cloud, signed in with the NPSSO the app keeps encrypted.
/// Opening it and loading its games take a while, so one stays open for the screens and streams.
class CloudAccount
{
public:
	/// storage_dir: for the lists of games, which hold no credentials
	CloudAccount(std::vector<std::byte> certificates, std::string storage_dir);

	enum class SignIn { ok, refused, failed };
	SignIn sign_in(const libchiaking::users::Npsso &npsso, const libchiaking::users::DeviceId &device, const std::string &correlation_id);

	/// Only after sign_in() was ok
	libchiaking::ChiakiNg &library() { return *library_; }
	const std::shared_ptr<libchiaking::users::PsUser> &player() const { return player_; }
	libchiaking::platform::DefaultPlatform &stock() { return stock_; }
	/// Makes a console known to the library, for as long as this object lives. Returns whether it is.
	bool remember(libchiaking::consoles::SavedConsole console, libchiaking::consoles::SavedPairing pairing);

	static std::shared_ptr<CloudAccount> current();
	/// The previous account closes now, or when the last stream that uses it ends.
	static void set_current(std::shared_ptr<CloudAccount> account);

private:
	libchiaking::platform::DefaultPlatform stock_;
	HttpWithCertificates http_;
	libchiaking::platform::DefaultPlatformFactory factory_;
	libchiaking::testing::InMemoryCredentialStore credentials_;
	libchiaking::testing::InMemoryConsoleStore consoles_;
	libchiaking::platform::DefaultStorageProvider records_;
	NoDatacenters datacenters_;
	std::optional<libchiaking::ChiakiNg> library_;
	std::shared_ptr<libchiaking::users::PsUser> player_;
};
