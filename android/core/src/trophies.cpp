// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
// The trophies of the game being played, read with the app's cloud account (cloud.cpp).
#include "account.hpp"
#include "jni_text.hpp"
#include "log.hpp"

#include <libchiaking/trophies.hpp>

#include <jni.h>

#include <algorithm>
#include <optional>
#include <string>
#include <string_view>

namespace catalog = libchiaking::catalog;
namespace trophies = libchiaking::trophies;
namespace users = libchiaking::users;

/// First line of an answer without data: "expired" when a new sign-in is needed, "busy" when PSN wants a break, or "failed"
static std::string_view refusal(const char *what, const users::Unanswered &why)
{
	using Reason = users::Unanswered::Reason;
	log_line('E', "trophies: no %s (reason %d, HTTP %d)", what, static_cast<int>(why.reason), why.http_status);
	switch(why.reason)
	{
		case Reason::signed_out:
		case Reason::sign_in_expired:
		case Reason::store_access_lapsed: return "expired";
		case Reason::rate_limited: return "busy";
		default: return "failed";
	}
}

static std::string_view grade(trophies::Grade grade)
{
	switch(grade)
	{
		case trophies::Grade::bronze: return "bronze";
		case trophies::Grade::silver: return "silver";
		case trophies::Grade::gold: return "gold";
		case trophies::Grade::platinum: return "platinum";
	}
	return "bronze";
}

/// Empty when there is no number
template<typename T> static std::string number(const std::optional<T> &value) { return value ? std::to_string(*value) : ""; }

extern "C" {

#define JNI_FCN(name) Java_com_metallic_chiaki_lib_CoreNative_##name

/// The games the account played last, newest first, on any console: "ok" and then a line each with title id and
/// name, separated by a tab. Or one of refusal()'s words. Blocks for the network; PSN is asked again after six
/// hours, or now with refresh.
JNIEXPORT jbyteArray JNICALL JNI_FCN(recentGames)(JNIEnv *env, jclass, jboolean refresh, jint most, jstring log_file)
{
	const SideLog log(string_from(env, log_file).c_str());
	const auto account = CloudAccount::current();
	if(!account)
		return bytes_of(env, "failed");
	auto &all = account->library().catalog();
	if(refresh)
		(void)all.clear_cache(catalog::CacheId::played_games);
	const auto games = all.played_games(*account->player());
	log_drain(account->stock());
	if(!games)
		return bytes_of(env, refusal("recent games", games.error().cause().value_or(users::Unanswered{})));
	std::string lines = "ok\n";
	for(int listed = 0; const auto &game : games.value())
	{
		// Such as ps5_native_game, but not ps4_videoservice_web_app
		if(!game.category.empty() && !game.category.contains("game"))
			continue;
		if(listed++ == most)
			break;
		lines += game.title.text() + '\t' + field(game.name) + '\n';
	}
	log_line('I', "trophies: %zu games in the play history", games.value().size());
	return bytes_of(env, lines);
}

/// The trophies of a game. "ok", then a line with the name, how many are earned and how many there are, then a line
/// for each trophy: number, grade, "earned" or not, when it was earned (ms since 1970), "hidden" or not, count so
/// far, count needed, percent of players who have it, name and description. Fields are separated by tabs and empty
/// when unknown. "none" for a game without trophies, or one of refusal()'s words. Blocks for the network.
JNIEXPORT jbyteArray JNICALL JNI_FCN(trophies)(JNIEnv *env, jclass, jstring title_id, jstring log_file)
{
	const SideLog log(string_from(env, log_file).c_str());
	const auto account = CloudAccount::current();
	const auto title = libchiaking::NpTitleId::parse(string_from(env, title_id));
	if(!account || !title)
		return bytes_of(env, account ? "none" : "failed");
	const auto found = account->library().trophies().current_trophies(*account->player(), *title);
	log_drain(account->stock());
	if(!found)
		return bytes_of(env, refusal("trophies", found.error()));
	if(!found.value())
		return bytes_of(env, "none");
	const auto &set = found.value()->title;
	std::string lines = "ok\n" + field(set.name) + '\t' + std::to_string(set.earned.total()) + '\t' + std::to_string(set.defined.total()) + '\n';
	for(const auto &trophy : found.value()->trophies.trophies)
	{
		const auto earned_at = trophy.earned_at ? std::optional(static_cast<long long>(trophy.earned_at->time_since_epoch().count())) : std::nullopt;
		const auto count = trophy.progress ? std::optional(trophy.progress->value) : std::nullopt;
		lines += std::to_string(trophy.id.value()) + '\t';
		lines += grade(trophy.grade);
		lines += std::string(trophy.earned ? "\tearned\t" : "\t\t") + number(earned_at) + (trophy.hidden ? "\thidden\t" : "\t\t")
			+ number(count) + '\t' + number(trophy.progress_target) + '\t' + number(trophy.earned_rate) + '\t'
			+ field(trophy.name) + '\t' + field(trophy.detail) + '\n';
	}
	log_line('I', "trophies: %zu read", found.value()->trophies.trophies.size());
	return bytes_of(env, lines);
}

}
