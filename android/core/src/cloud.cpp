// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
// The app's cloud account: sign-in and the games it can stream. The streams are in session.cpp.
#include "account.hpp"
#include "log.hpp"

#include <jni.h>

#include <algorithm>
#include <array>
#include <cstddef>
#include <fstream>
#include <iterator>
#include <span>
#include <string>
#include <string_view>
#include <vector>

namespace catalog = libchiaking::catalog;
namespace users = libchiaking::users;

static std::string string_from(JNIEnv *env, jstring text)
{
	const char *chars = text ? env->GetStringUTFChars(text, nullptr) : nullptr;
	std::string result = chars ? chars : "";
	if(chars)
		env->ReleaseStringUTFChars(text, chars);
	return result;
}

/// UTF-8 as bytes: NewStringUTF() aborts on text that is not modified UTF-8
static jbyteArray bytes_of(JNIEnv *env, std::string_view text)
{
	const auto size = static_cast<jsize>(text.size());
	jbyteArray result = env->NewByteArray(size);
	if(result)
		env->SetByteArrayRegion(result, 0, size, reinterpret_cast<const jbyte *>(text.data()));
	return result;
}

static std::vector<std::byte> read_file(const std::string &path)
{
	std::ifstream file(path, std::ios::binary);
	const std::string text{std::istreambuf_iterator<char>(file), {}};
	const auto bytes = std::as_bytes(std::span{text});
	return {bytes.begin(), bytes.end()};
}

/// One field of a line; names come from the store
static std::string field(std::string text)
{
	std::ranges::replace_if(text, [](char c) { return static_cast<unsigned char>(c) < 0x20; }, ' ');
	return text;
}

extern "C" {

#define JNI_FCN(name) Java_com_metallic_chiaki_lib_CoreNative_##name

/// Signs in, blocking for the network. device: from an earlier call, or empty. Returns the device id to keep
/// with the NPSSO, "refused" when a new sign-in is needed, or "failed".
JNIEXPORT jbyteArray JNICALL JNI_FCN(cloudOpen)(JNIEnv *env, jclass, jstring npsso_text, jstring device_text,
	jstring correlation_id, jstring ca_file, jstring storage_dir, jstring log_file)
{
	using SignIn = CloudAccount::SignIn;
	const int log = log_open(string_from(env, log_file).c_str(), false);
	log_line('I', "cloud: opening the account, chiaki-ng-core engine");
	auto account = std::make_shared<CloudAccount>(read_file(string_from(env, ca_file)), string_from(env, storage_dir));
	std::string secret = string_from(env, npsso_text);
	const users::Npsso npsso{std::string_view{secret}};
	std::ranges::fill(secret, '\0');
	auto device = users::DeviceId::parse(string_from(env, device_text));
	if(!device)
		device = users::DeviceId::generate(account->stock().random());
	const auto result = npsso.refusal() ? SignIn::refused
		: !device ? SignIn::failed
		: account->sign_in(npsso, *device, string_from(env, correlation_id));
	if(result == SignIn::ok)
	{
		log_line('I', "cloud: signed in");
		CloudAccount::set_current(std::move(account));
	}
	log_close(log);
	return bytes_of(env, result == SignIn::ok ? device->view()
		: result == SignIn::refused ? std::string_view{"refused"} : std::string_view{"failed"});
}

JNIEXPORT jboolean JNICALL JNI_FCN(cloudIsOpen)(JNIEnv *, jclass) { return CloudAccount::current() != nullptr; }

JNIEXPORT void JNICALL JNI_FCN(cloudClose)(JNIEnv *, jclass) { CloudAccount::set_current(nullptr); }

/// The account's PS5 cloud games, a line each: product id, "owned" or "included" (in the plan, but not added to
/// the library yet), name and cover address, separated by tabs. Blocks for the network, a minute or more the
/// first time. Null on failure. refresh: read the library again even if it was read recently.
JNIEXPORT jbyteArray JNICALL JNI_FCN(cloudGames)(JNIEnv *env, jclass, jboolean refresh, jstring log_file)
{
	const auto account = CloudAccount::current();
	if(!account)
		return nullptr;
	const int log = log_open(string_from(env, log_file).c_str(), false);
	auto &all = account->library().catalog();
	if(refresh)
		(void)all.clear_cache(catalog::CacheId::libraries);
	const auto games = all.process_library_and_list(*account->player());
	log_drain(account->stock());
	if(!games)
	{
		const auto &cause = games.error().cause();
		log_line('E', "cloud: no games (reason %d, cause %d, HTTP %d)", static_cast<int>(games.error().reason()),
			cause ? static_cast<int>(cause->reason) : -1, games.error().http_status());
		log_close(log);
		return nullptr;
	}
	std::string lines;
	size_t owned = 0, included = 0;
	for(const auto &game : games.value()->visible())
	{
		// The older PS4 service takes no new sessions, and a bundle is not started itself
		if(game.title().service() != catalog::ServiceGeneration::ps5_cloud || game.is_bundle())
			continue;
		const bool is_owned = game.standing() == catalog::Standing::in_library;
		if(!is_owned && !game.plays_through_subscription())
			continue;
		++(is_owned ? owned : included);
		lines += game.product_id().text() + '\t' + (is_owned ? "owned" : "included") + '\t'
			+ field(game.title().name()) + '\t' + field(game.title().cover_url()) + '\n';
	}
	log_line('I', "cloud: %zu games listed, %zu in the library and %zu more in the plan", games.value()->visible().size(), owned, included);
	log_close(log);
	return bytes_of(env, lines);
}

/// Where cloudGames() is: catalog::FetchStep, pages read, and pages expected or -1
JNIEXPORT jintArray JNICALL JNI_FCN(cloudGamesProgress)(JNIEnv *env, jclass)
{
	std::array<jint, 3> values{0, 0, -1};
	if(const auto account = CloudAccount::current())
	{
		const auto state = account->library().catalog().fetch_state(*account->player());
		values = {static_cast<jint>(state.step()), static_cast<jint>(state.pages_read()),
			state.pages_expected() ? static_cast<jint>(*state.pages_expected()) : -1};
	}
	jintArray result = env->NewIntArray(values.size());
	if(result)
		env->SetIntArrayRegion(result, 0, values.size(), values.data());
	return result;
}

}
