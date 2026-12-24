// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
// The games on the account's PS5 consoles: listing them, their art, and starting one. With the app's cloud account (cloud.cpp).
#include "account.hpp"
#include "answers.hpp"
#include "jni_text.hpp"
#include "log.hpp"

#include <libchiaking/consoles.hpp>

#include <jni.h>

#include <algorithm>
#include <array>
#include <charconv>
#include <chrono>
#include <cstddef>
#include <memory>
#include <optional>
#include <ranges>
#include <string>
#include <string_view>
#include <utility>
#include <variant>
#include <vector>

namespace catalog = libchiaking::catalog;
namespace consoles = libchiaking::consoles;
namespace users = libchiaking::users;

using HardwareBytes = std::array<std::byte, consoles::HardwareId::size>;

/// Twelve hex digits
static std::optional<consoles::HardwareId> hardware_id_from(std::string_view hex)
{
	HardwareBytes bytes;
	if(hex.size() != 2 * bytes.size())
		return std::nullopt;
	for(size_t i = 0; i < bytes.size(); i++)
	{
		unsigned value = 0;
		const char *begin = hex.data() + 2 * i;
		if(std::from_chars(begin, begin + 2, value, 16).ptr != begin + 2)
			return std::nullopt;
		bytes[i] = static_cast<std::byte>(value);
	}
	return consoles::HardwareId::from_bytes(bytes);
}

/// The core lists games only for consoles it knows as paired. Listing and starting go through PSN, which never sees the
/// keys, so the core gets made-up ones here instead of the app's.
static std::shared_ptr<consoles::Console> known_console(CloudAccount &account, std::string_view hex, const std::string &name)
{
	const auto id = hardware_id_from(hex);
	if(!id)
		return nullptr;
	auto &known = account.library().consoles();
	if(auto console = known.find(*id))
		return console;
	std::array<std::byte, consoles::PairingKeys::registration_key_size> registration{};
	std::array<std::byte, consoles::PairingKeys::remote_play_key_size> remote_play{};
	registration.fill(std::byte{0x31});
	remote_play.fill(std::byte{0x31});
	auto keys = consoles::PairingKeys::create(registration, remote_play, 2);
	const auto label = consoles::ConsoleName::create(name, consoles::ConsoleName::Source::pairing);
	if(!keys || !account.remember(consoles::SavedConsole{*id, consoles::Firmware{consoles::Firmware::Family::ps5_1},
			label.value_or(consoles::ConsoleName::of(consoles::Generation::ps5))},
			consoles::SavedPairing{account.player()->account_id(), *id, std::move(*keys)}))
		return nullptr;
	return known.find(*id);
}

extern "C" {

#define JNI_FCN(name) Java_com_metallic_chiaki_lib_CoreNative_##name

/// The games played lately on these consoles. consoles: a line each with the MAC address as twelve hex digits and the
/// name, separated by a tab. Returns "ok" and then a line for each game, the last played first: MAC address, title id,
/// name, cover address, concept id, and when it was last played (ms since 1970, or empty), separated by tabs. Or one
/// of refusal()'s words. Blocks for the network.
JNIEXPORT jbyteArray JNICALL JNI_FCN(consoleGames)(JNIEnv *env, jclass, jstring consoles_text, jint most, jstring log_file)
{
	const SideLog log(string_from(env, log_file).c_str());
	const auto account = CloudAccount::current();
	if(!account)
		return bytes_of(env, "failed");
	const std::string text = string_from(env, consoles_text);
	std::vector<std::pair<std::string, std::shared_ptr<consoles::Console>>> asked;
	for(size_t begin = 0; begin < text.size();)
	{
		const size_t end = std::min(text.find('\n', begin), text.size());
		const std::string line = text.substr(begin, end - begin);
		const size_t tab = std::min(line.find('\t'), line.size());
		if(auto console = known_console(*account, std::string_view{line}.substr(0, tab), tab < line.size() ? line.substr(tab + 1) : ""))
			asked.emplace_back(line.substr(0, tab), std::move(console));
		begin = end + 1;
	}
	const auto shelves = account->library().consoles().recently_played(*account->player(), {});
	log_drain(account->stock());
	if(!shelves)
		return bytes_of(env, refusal("games", "games", shelves.error()));
	std::string lines = "ok\n";
	for(const auto &[hex, console] : asked)
	{
		const auto shelf = std::ranges::find(shelves.value(), console, &consoles::RecentlyPlayed::console);
		if(shelf == shelves.value().end())
		{
			log_line('W', "games: PSN lists no such console");
			continue;
		}
		for(const auto &game : shelf->titles | std::views::take(most))
		{
			const auto &used = game.last_used();
			const auto at = used ? std::optional(static_cast<long long>(
				std::chrono::duration_cast<std::chrono::milliseconds>(used->at.time_since_epoch()).count())) : std::nullopt;
			lines += hex + '\t' + field(game.title_id()) + '\t' + field(game.name()) + '\t' + field(game.cover_url()) + '\t'
				+ field(game.concept_id()) + '\t' + number(at) + '\n';
		}
		log_line('I', "games: %zu played lately", shelf->titles.size());
	}
	return bytes_of(env, lines);
}

/// The store's art of a game: "ok", then a line with the addresses of the background, the figure in front of it and the
/// logo, separated by tabs. The figure is empty when the background is one finished picture, the logo when there is
/// none. "none" without art, or "failed". Blocks for the network; the core keeps the answer for a day.
JNIEXPORT jbyteArray JNICALL JNI_FCN(gameArt)(JNIEnv *env, jclass, jstring concept_id, jstring log_file)
{
	const SideLog log(string_from(env, log_file).c_str());
	const auto account = CloudAccount::current();
	const auto id = catalog::ConceptId::parse(string_from(env, concept_id));
	if(!account || !id)
		return bytes_of(env, account ? "none" : "failed");
	const auto details = account->library().catalog().details_of(*account->player(), *id);
	log_drain(account->stock());
	if(!details)
	{
		const auto reason = details.error().reason();
		log_line('W', "games: no art (reason %d, HTTP %d)", static_cast<int>(reason), details.error().http_status());
		return bytes_of(env, reason == catalog::ConceptDetailsReason::not_listed ? "none" : "failed");
	}
	if(!details.value().key_art)
		return bytes_of(env, "none");
	std::string line = "ok\n";
	if(const auto *layers = std::get_if<catalog::LayeredArt>(&details.value().key_art->choice()))
		line += layers->background.url() + '\t' + layers->hero.url() + '\t' + layers->logo.url();
	else if(const auto *hub = std::get_if<catalog::GameHubArt>(&details.value().key_art->choice()))
		line += hub->cover.url() + "\t\t" + (hub->logo ? hub->logo->url() : "");
	return bytes_of(env, line);
}

/// Asks PSN to start a game on the console, and waits up to ten seconds for the outcome: "ok", "refused" when the console
/// could not start it, "late" when it did not say in time, "none" when the console does not have the game, or one of
/// refusal()'s words. Only for a console consoleGames() has listed.
JNIEXPORT jbyteArray JNICALL JNI_FCN(startGame)(JNIEnv *env, jclass, jstring mac, jstring name, jstring title_id, jstring log_file)
{
	using Failure = consoles::StartFailure::Reason;
	const SideLog log(string_from(env, log_file).c_str());
	const auto account = CloudAccount::current();
	const auto console = account ? known_console(*account, string_from(env, mac), string_from(env, name)) : nullptr;
	if(!console)
		return bytes_of(env, "failed");
	const auto titles = console->titles(*account->player(), {});
	log_drain(account->stock());
	if(!titles)
	{
		if(titles.error().unanswered)
			return bytes_of(env, refusal("games", "games", *titles.error().unanswered));
		log_line('E', "games: not listed (reason %d)", static_cast<int>(titles.error().reason));
		return bytes_of(env, "failed");
	}
	const auto title = std::ranges::find(titles.value(), string_from(env, title_id), &consoles::InstalledTitle::title_id);
	if(title == titles.value().end())
		return bytes_of(env, "none");
	log_line('I', "games: asking the console to start a game");
	const auto started = console->start(*title, *account->player(), nullptr, {});
	log_drain(account->stock());
	if(started)
	{
		const bool completed = started.value() == consoles::StartState::completed;
		log_line('I', "games: %s", completed ? "started" : "the console could not start it");
		return bytes_of(env, completed ? "ok" : "refused");
	}
	const auto &failure = started.error();
	log_line('W', "games: start failed (reason %d, reached %d)", static_cast<int>(failure.reason), static_cast<int>(failure.reached));
	if(failure.reason == Failure::unanswered && failure.unanswered)
		return bytes_of(env, refusal("games", "answer", *failure.unanswered));
	return bytes_of(env, failure.reason == Failure::timed_out ? "late" : failure.reason == Failure::refused ? "refused" : "failed");
}

}
