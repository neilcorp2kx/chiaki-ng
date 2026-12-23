// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
// Cloud streaming check: signs in to PSN with the NPSSO of the app's sign-in page and reports what the
// account can stream. The sign-in lives in memory only and is gone when the check returns.
#include "certificates.hpp"
#include "log.hpp"
#include "no_datacenters.hpp"

#include <libchiaking/catalog.hpp>
#include <libchiaking/chiaki_ng.hpp>
#include <libchiaking/detail/diagnostics/log_queue.hpp>
#include <libchiaking/platform/default.hpp>
#include <libchiaking/testing/in_memory_console_store.hpp>
#include <libchiaking/testing/in_memory_credential_store.hpp>
#include <libchiaking/testing/in_memory_record_store.hpp>
#include <libchiaking/users.hpp>

#include <jni.h>

#include <algorithm>
#include <cstddef>
#include <format>
#include <fstream>
#include <iterator>
#include <span>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace catalog = libchiaking::catalog;
namespace platform = libchiaking::platform;
namespace users = libchiaking::users;

static void drain_log(platform::DefaultPlatform &stock)
{
	while(const auto record = stock.log().read())
	{
		switch(record->severity())
		{
			case platform::LogSeverity::error: log_line('E', "%s", record->c_str()); break;
			case platform::LogSeverity::warning: log_line('W', "%s", record->c_str()); break;
			case platform::LogSeverity::info: log_line('I', "%s", record->c_str()); break;
			default: break;
		}
	}
}

static std::vector<std::byte> read_file(const std::string &path)
{
	std::ifstream file(path, std::ios::binary);
	const std::string text{std::istreambuf_iterator<char>(file), {}};
	const auto bytes = std::as_bytes(std::span{text});
	return {bytes.begin(), bytes.end()};
}

static std::string check(platform::DefaultPlatform &stock, const users::Npsso &npsso, const std::string &correlation_id,
	std::vector<std::byte> certificates)
{
	HttpWithCertificates http{stock.http(), std::move(certificates)};
	platform::DefaultPlatformFactory factory{platform::PlatformProviders{
		.threading = &stock.threading(), .clock = &stock.clock(), .wall_clock = &stock.wall_clock(),
		.random = &stock.random(), .network = &stock.network(), .crypto = &stock.crypto(), .http = &http,
		.websocket = &stock.websocket(), .diagnostics = &stock.log()}};
	libchiaking::testing::InMemoryCredentialStore credentials{stock.threading()};
	libchiaking::testing::InMemoryConsoleStore consoles{stock.threading()};
	libchiaking::testing::InMemoryRecordStore records{stock.threading()};
	NoDatacenters datacenters;
	auto library = libchiaking::ChiakiNg::open(factory, {credentials, consoles, datacenters, nullptr, records});
	const auto device = users::DeviceId::generate(stock.random());
	if(!library || !device)
		return "The new engine could not be opened.";

	auto user = library->users().sign_in(npsso, *device, correlation_id);
	drain_log(stock);
	if(!user)
	{
		const auto &error = user.error();
		return std::format("Sign-in: failed ({}, HTTP {}, at {})\n{}", error.name(), error.http_status(), error.step(), error.cause());
	}
	auto &player = *user.value();
	std::string report = "Sign-in: OK\n";

	const auto membership = player.get_my_membership();
	drain_log(stock);
	report += membership
		? std::format("PlayStation Plus: {}\n", users::Membership::name_of(membership->membership.tier()))
		: std::format("PlayStation Plus: could not be read (reason {}, HTTP {})\n",
			static_cast<int>(membership.error().reason), membership.error().http_status);

	// Not cloud_access_of(): it only asks the older PS4 service, whose client id PSN no longer accepts.
	const auto games = library->catalog().process_library_and_list(player);
	drain_log(stock);
	if(!games)
	{
		const auto &cause = games.error().cause();
		return report + std::format("Games: could not be listed (reason {}, cause {}, HTTP {})", static_cast<int>(games.error().reason()),
			cause ? static_cast<int>(cause->reason) : -1, games.error().http_status());
	}
	const auto visible = games.value()->visible();
	const auto on_ps5_cloud = [](const catalog::MyGame &game) { return game.title().service() == catalog::ServiceGeneration::ps5_cloud; };
	const auto ps5 = std::ranges::count_if(visible, on_ps5_cloud);
	const auto owned = std::ranges::count_if(visible, &catalog::MyGame::is_owned);
	report += std::format("Games listed: {} ({} on PS5 cloud streaming, {} owned)\n", visible.size(), ps5, owned);

	// Everything that is checked before a stream, for one PS5 game: an owned one if there is one. No server is asked for.
	auto game = std::ranges::find_if(visible, [&](const auto &g) { return on_ps5_cloud(g) && g.is_owned() && !g.is_bundle(); });
	if(game == visible.end())
		game = std::ranges::find_if(visible, [&](const auto &g) { return on_ps5_cloud(g) && g.plays_through_subscription() && !g.is_bundle(); });
	std::string names;
	if(game != visible.end())
	{
		const auto verdict = library->catalog().clear_for_launch(player, game->product_id());
		drain_log(stock);
		if(verdict.is_allowed())
			report += "Start check for one PS5 game: OK\n";
		else
		{
			static constexpr const char *kinds[] = {"not listed", "hidden", "must be bought", "must be added to the library", "needs Premium",
				"refused before by the service", "not streamable", "not announced", "not released", "no trusted clock", "a check failed",
				"invalid title", "title taken down", "streaming unavailable", "purchase needed", "unexpected entitlement", "a bundle"};
			const auto &refusal = *verdict.refusal();
			const auto cause = refusal.cause();
			report += std::format("Start check for one PS5 game: {}", kinds[static_cast<size_t>(refusal.kind())]);
			if(cause)
				report += std::format(" (reason {}, HTTP {})", static_cast<int>(cause->reason()), cause->http_status());
			report += "\n";
		}
		names += std::format("- {} (checked)\n", game->title().name());
	}
	for(size_t i = 0; i < visible.size() && i < 10; i++)
		names += std::format("- {}\n", visible[i].title().name());
	return report + names;
}

/// Blocks for the network. Returns the report as UTF-8.
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_metallic_chiaki_lib_CoreNative_cloudCheck(JNIEnv *env, jclass,
	jstring npsso_text, jstring correlation_id_text, jstring ca_file_text, jstring log_file_text)
{
	const auto text = [env](jstring string) {
		const char *chars = env->GetStringUTFChars(string, nullptr);
		std::string result = chars ? chars : "";
		if(chars)
			env->ReleaseStringUTFChars(string, chars);
		return result;
	};
	log_open(text(log_file_text).c_str(), false);
	log_line('I', "cloud check: chiaki-ng-core engine");
	std::string report;
	{
		platform::DefaultPlatform stock;
		std::string secret = text(npsso_text);
		const users::Npsso npsso{std::string_view{secret}};
		std::fill(secret.begin(), secret.end(), '\0');
		report = npsso.refusal() ? "The sign-in page did not give a usable sign-in token." : check(stock, npsso, text(correlation_id_text), read_file(text(ca_file_text)));
		drain_log(stock);
	}
	// Without the game names: the log may be shared.
	log_line('I', "cloud check: %s", report.substr(0, report.find("\n- ")).c_str());
	log_close();
	const auto size = static_cast<jsize>(report.size());
	jbyteArray result = env->NewByteArray(size);
	if(result)
		env->SetByteArrayRegion(result, 0, size, reinterpret_cast<const jbyte *>(report.data()));
	return result;
}
