// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
// Home streaming on chiaki-ng-core (libchiaking), behind the same Kotlin Session as chiaki-jni.
#include "account.hpp"
#include "audio.hpp"
#include "certificates.hpp"
#include "default_route.hpp"
#ifdef CORE_DEMO
#include "demo.hpp"
#endif
#include "jni_text.hpp"
#include "log.hpp"
#include "microphone.hpp"
#include "no_datacenters.hpp"
#include "video.hpp"

#include <libchiaking/chiaki_ng.hpp>
#include <libchiaking/consoles.hpp>
#include <libchiaking/platform/default.hpp>
#include <libchiaking/platform/platform.hpp>
#include <libchiaking/play.hpp>
#include <libchiaking/testing/in_memory_console_store.hpp>
#include <libchiaking/testing/in_memory_credential_store.hpp>
#include <libchiaking/testing/in_memory_record_store.hpp>
#include <libchiaking/users.hpp>

#include <android/native_window_jni.h>
#include <jni.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <thread>

namespace catalog = libchiaking::catalog;
namespace play = libchiaking::play;
namespace consoles = libchiaking::consoles;
namespace media = libchiaking::media;
namespace controllers = libchiaking::controllers;
namespace platform = libchiaking::platform;

static JavaVM *vm = nullptr;

/// The calling thread's JNIEnv. A native thread is attached once and detached when it exits.
static JNIEnv *jni_env()
{
	JNIEnv *env = nullptr;
	if(vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK)
		return env;
	struct Attachment
	{
		~Attachment() { vm->DetachCurrentThread(); }
	};
	if(vm->AttachCurrentThread(&env, nullptr) != JNI_OK)
		return nullptr;
	static thread_local Attachment attachment;
	(void)attachment;
	return env;
}

template <size_t N>
static std::optional<std::array<std::byte, N>> bytes_from(JNIEnv *env, jbyteArray array)
{
	if(!array || env->GetArrayLength(array) != static_cast<jsize>(N))
		return std::nullopt;
	std::array<std::byte, N> result;
	env->GetByteArrayRegion(array, 0, N, reinterpret_cast<jbyte *>(result.data()));
	return result;
}

/// A Java string of UTF-8 text, null if it is empty. Java replaces what is malformed; NewStringUTF() would abort
/// on anything that is not modified UTF-8, and some of the text comes from the console or PSN.
static jstring java_string(JNIEnv *env, std::string_view text)
{
	if(text.empty())
		return nullptr;
	jstring result = nullptr;
	jclass cls = env->FindClass("java/lang/String");
	jbyteArray bytes = bytes_of(env, text);
	jstring charset = env->NewStringUTF("UTF-8");
	if(cls && bytes && charset)
	{
		const jmethodID constructor = env->GetMethodID(cls, "<init>", "([BLjava/lang/String;)V");
		result = static_cast<jstring>(env->NewObject(cls, constructor, bytes, charset));
	}
	env->DeleteLocalRef(charset);
	env->DeleteLocalRef(bytes);
	env->DeleteLocalRef(cls);
	return result;
}

/// The Kotlin Session's private event functions
class JavaEvents
{
public:
	JavaEvents(JNIEnv *env, jobject session) : session_(env->NewGlobalRef(session))
	{
		jclass cls = env->GetObjectClass(session);
		connected_ = env->GetMethodID(cls, "eventConnected", "()V");
		login_pin_ = env->GetMethodID(cls, "eventLoginPinRequest", "(Z)V");
		quit_ = env->GetMethodID(cls, "eventQuit", "(ILjava/lang/String;)V");
		rumble_ = env->GetMethodID(cls, "eventRumble", "(II)V");
		status_ = env->GetMethodID(cls, "eventStatus", "(Ljava/lang/String;)V");
		led_ = env->GetMethodID(cls, "eventLedColor", "(III)V");
		player_ = env->GetMethodID(cls, "eventPlayerIndex", "(I)V");
	}
	~JavaEvents()
	{
		if(JNIEnv *env = jni_env())
			env->DeleteGlobalRef(session_);
	}
	JavaEvents(const JavaEvents &) = delete;
	JavaEvents &operator=(const JavaEvents &) = delete;

	void connected() { call(connected_); }
	void login_pin(bool incorrect) { call(login_pin_, static_cast<jboolean>(incorrect)); }
	void rumble(int left, int right) { call(rumble_, left, right); }
	void led(int red, int green, int blue) { call(led_, red, green, blue); }
	void player(int index) { call(player_, index); }
	void status(const char *text) { with_text(text, [this](JNIEnv *env, jstring s) { env->CallVoidMethod(session_, status_, s); }); }
	void quit(int reason, const std::string &text)
	{
		with_text(text.c_str(), [this, reason](JNIEnv *env, jstring s) { env->CallVoidMethod(session_, quit_, reason, s); });
	}

private:
	static void clear(JNIEnv *env)
	{
		if(env->ExceptionCheck())
		{
			env->ExceptionDescribe();
			env->ExceptionClear();
		}
	}
	template <class... Args> void call(jmethodID method, Args... args)
	{
		if(JNIEnv *env = jni_env())
		{
			env->CallVoidMethod(session_, method, args...);
			clear(env);
		}
	}
	template <class F> void with_text(const char *text, F &&f)
	{
		JNIEnv *env = jni_env();
		if(!env)
			return;
		jstring string = java_string(env, text);
		f(env, string);
		clear(env);
		if(string)
			env->DeleteLocalRef(string);
	}

	jobject session_;
	jmethodID connected_, login_pin_, quit_, rumble_, status_, led_, player_;
};

/// Haptics PCM (stereo 16 bit) as rumble, like chiaki-jni.c and the desktop GUI
class HapticsRumble
{
public:
	explicit HapticsRumble(int percent) : percent_(static_cast<uint32_t>(std::max(percent, 0))) {}

	std::optional<std::pair<int, int>> add(std::span<const std::byte> pcm)
	{
		const size_t count = pcm.size() / 4;
		if(count == 0 || percent_ == 0)
			return std::nullopt;
		std::array<uint32_t, 2> sum{};
		for(size_t i = 0; i < count * 2; i++)
		{
			int16_t sample;
			std::memcpy(&sample, pcm.data() + i * 2, sizeof(sample));
			sum[i % 2] += static_cast<uint32_t>(std::abs(static_cast<int>(sample))) * 2;
		}
		for(size_t c = 0; c < 2; c++)
			max_[c] = std::max(max_[c], sum[c] / static_cast<uint32_t>(count));
		if(++packets_ < packets_per_rumble)
			return std::nullopt;
		std::array<int, 2> out{};
		for(size_t c = 0; c < 2; c++)
			out[c] = max_[c] > min_strength ? static_cast<int>(std::min(max_[c] * percent_ / 100 / 256, 255u)) : 0;
		max_ = {};
		packets_ = 0;
		const bool on = out[0] != 0 || out[1] != 0;
		if(!on && !rumbling_)
			return std::nullopt;
		rumbling_ = on;
		return std::pair{out[0], out[1]};
	}

private:
	static constexpr int packets_per_rumble = 3;
	static constexpr uint32_t min_strength = 100;
	const uint32_t percent_;
	std::array<uint32_t, 2> max_{};
	int packets_ = 0;
	bool rumbling_ = false;
};

// Values of ChiakiQuitReason, which the app's QuitReason uses
enum Quit : int
{
	quit_stopped = 1, quit_request_unknown = 2, quit_request_refused = 3, quit_in_use = 4, quit_version = 6,
	quit_ctrl_unknown = 7, quit_ctrl_refused = 9, quit_stream_unknown = 10, quit_remote_shutdown = 12
};

static int quit_reason(const play::Outcome &outcome)
{
	using Ending = play::Outcome::Ending;
	using Cause = play::EndReason::Cause;
	using Reason = play::ConsoleQuit::Reason;
	if(outcome.ending() == Ending::left || outcome.ending() == Ending::finished)
		return quit_stopped;
	if(const auto &quit = outcome.quit())
	{
		if(quit->reason() == Reason::time_limit_reached || quit->reason() == Reason::trial_ended)
			return quit_remote_shutdown;
		if(quit->reason() < Reason::time_limit_reached) // same order as ChiakiQuitReason, without NONE
			return static_cast<int>(quit->reason()) + 1;
	}
	switch(outcome.cause().value_or(Cause::connection_lost))
	{
		case Cause::session_request_in_use: return quit_in_use;
		case Cause::session_request_connection_refused: return quit_request_refused;
		case Cause::session_request_version_mismatch: return quit_version;
		case Cause::session_request_truncated:
		case Cause::session_request_network_failure:
		case Cause::session_request_timeout:
		case Cause::session_request_invalid_response:
		case Cause::session_request_too_large:
		case Cause::session_request_refused: return quit_request_unknown;
		case Cause::control_connection_refused: return quit_ctrl_refused;
		case Cause::control_failed:
		case Cause::control_network_failure:
		case Cause::control_timeout:
		case Cause::control_truncated:
		case Cause::control_invalid_response:
		case Cause::control_too_large:
		case Cause::control_refused:
		case Cause::control_handoff_failure: return quit_ctrl_unknown;
		default: return quit_stream_unknown;
	}
}

/// Same texts as chiaki-jni.c, which the app's connect screens match on
static const char *status_text(play::ConnectStep step)
{
	switch(step)
	{
		case play::ConnectStep::waking_console: return "Waking the console…";
		case play::ConnectStep::requesting_session: return "Requesting a Remote Play session…";
		case play::ConnectStep::opening_control: return "The console accepted the connection…";
		case play::ConnectStep::measuring_connection: return "Measuring the network…";
		case play::ConnectStep::starting_stream: return "Starting the video stream…";
		default: return nullptr;
	}
}

/// What the app's connect screens match on, see ConnectProgress.kt
static std::string status_text(const play::LaunchProgress &progress)
{
	using enum play::LaunchActivity;
	switch(progress.activity().value_or(clearing_with_catalog))
	{
		case loading_library: return "Checking your games…";
		case reserving_server: return "Asking for a server…";
		case measuring_datacenters:
		case waiting_for_datacenter_choice:
		case measuring_bandwidth: return "Finding the nearest server…";
		case allocating_server:
			if(const auto place = progress.queue_position())
				return "Waiting for a server…\nPlace " + std::to_string(*place) + " in the queue";
			return "Waiting for a server…";
		case migrating_data:
			if(const auto percent = progress.migration_percent())
				return "Moving your saved data…\n" + std::to_string(*percent) + "%";
			return "Moving your saved data…";
		case connecting_to_server: return "Connecting to the server…";
		default: return "Checking the game…";
	}
}

static std::string refusal_text(const catalog::LaunchRefusal &refusal)
{
	using enum catalog::LaunchRefusal::Kind;
	switch(refusal.kind())
	{
		case add_to_library: return "Add this game to your library in the PlayStation Store first.";
		case buy_to_stream:
		case purchase_needed: return "This game has to be bought before you can stream it.";
		case needs_premium: return "This game needs PlayStation Plus Premium.";
		case not_streamable:
		case streaming_unavailable:
		case title_taken_down:
		case refused_by_service: return "PlayStation does not stream this game right now.";
		case unannounced:
		case not_released: return "This game is not out yet.";
		case check_unavailable: return "The game could not be checked. Try again in a moment.";
		default: return "PlayStation does not list this game for your account.";
	}
}

static std::string refusal_text(const play::LaunchRefused &refused)
{
	using enum play::LaunchRefused::Kind;
	switch(refused.kind())
	{
		case not_cleared:
			if(const auto *refusal = refused.clearance())
				return refusal_text(*refusal);
			break;
		case privacy_settings: return "Review the privacy settings of your PlayStation account first.";
		case membership_rejected:
		case outside_streaming_plan: return "Your PlayStation Plus plan does not include streaming this game.";
		case no_reachable_datacenter: return "No PlayStation server could be reached with a good enough connection.";
		case no_server: return "No server became free. Try again later.";
		case sign_in_expired: return "Your cloud sign-in has expired. Sign out of cloud games and in again.";
		case store_region: return "This game belongs to another PlayStation Store region.";
		default: break;
	}
	std::string text = "PlayStation did not start the game.";
	if(refused.http_status())
		text += " (HTTP " + std::to_string(refused.http_status()) + ")";
	return text;
}

static std::string refusal_text(const play::StartRefusal &refusal)
{
	using enum play::StartRefusal::Kind;
	switch(refusal.kind())
	{
		case busy: return "The last game is still closing. Try again in a moment.";
		case needs_psn_sign_in:
		case sign_in_expired: return "Your cloud sign-in has expired. Sign out of cloud games and in again.";
		default: return "The cloud stream could not be started.";
	}
}

/// Over PSN, with the words of the app's connect screens for it
static const char *internet_status_text(play::ConnectStep step)
{
	switch(step)
	{
		case play::ConnectStep::finding_console: return "Checking the network…";
		case play::ConnectStep::opening_account_session: return "Creating a PSN session…";
		case play::ConnectStep::waking_console: return "Asking the console to join…";
		case play::ConnectStep::reaching_console: return "Connecting to the console through PSN…";
		case play::ConnectStep::pairing: return "Registering with the console…";
		case play::ConnectStep::opening_stream_route: return "Opening the data connection…";
		default: return status_text(step);
	}
}

/// A console reached over PSN with the app's own PSN sign-in
struct InternetRequest
{
	std::string token;
	std::chrono::system_clock::time_point token_expires_at;
	libchiaking::AccountId account;
	consoles::DeviceUid device_uid;
	consoles::HardwareId hardware_id;
	consoles::Firmware firmware;
	consoles::PairingKeys keys;
	std::vector<std::byte> certificates;
	play::Preferences preferences;
	int haptics_percent;
};

/// A game to stream from the cloud
struct CloudRequest
{
	std::shared_ptr<CloudAccount> account;
	catalog::ProductId title;
	play::Preferences preferences;
	int haptics_percent;
};

struct Request
{
	std::string host;
	consoles::HardwareId hardware_id;
	consoles::Firmware firmware;
	consoles::PairingKeys keys;
	play::Preferences preferences;
	int haptics_percent;
};

class CoreSession final : private media::MediaSink, private play::SessionEvents
{
public:
	CoreSession(JNIEnv *env, jobject java_session, Request request)
		: java_(env, java_session), haptics_(request.haptics_percent),
		preferences_(request.preferences), generation_(request.firmware.generation()),
		hardware_id_(request.hardware_id),
		credentials_(stock_.threading()), saved_consoles_(stock_.threading()), records_(stock_.threading()),
		video_(make_video())
	{
		start_log_thread();
		ready_ = prepare(std::move(request));
	}

	CoreSession(JNIEnv *env, jobject java_session, CloudRequest request)
		: java_(env, java_session), haptics_(request.haptics_percent), account_(std::move(request.account)),
		title_(std::move(request.title)), preferences_(request.preferences), generation_(consoles::Generation::ps5),
		hardware_id_(*consoles::HardwareId::from_bytes(std::array<std::byte, consoles::HardwareId::size>{})),
		credentials_(stock_.threading()), saved_consoles_(stock_.threading()), records_(stock_.threading()),
		video_(make_video())
	{
		start_log_thread();
		library_ = account_->library();
		player_ = account_->player();
		ready_ = true;
	}

	CoreSession(JNIEnv *env, jobject java_session, InternetRequest request)
		: java_(env, java_session), haptics_(request.haptics_percent), preferences_(request.preferences),
		generation_(request.firmware.generation()), hardware_id_(request.hardware_id),
		credentials_(stock_.threading()), saved_consoles_(stock_.threading()), records_(stock_.threading()),
		internet_(std::make_unique<Internet>(stock_, std::move(request.certificates))), video_(make_video())
	{
		start_log_thread();
		ready_ = prepare(std::move(request));
	}

	~CoreSession() override
	{
		stop(play::Leave::disconnect);
		join();
		microphone_.stop(); // its thread uses the session
		video_.set_window(nullptr); // its threads use live_
		live_ = nullptr;
		session_.reset();
		library_.reset();
		log_stop_ = true;
		log_thread_.join();
	}

	bool ready() const { return ready_; }
	/// The log the session writes to: the one opened just before it was created
	const int log = log_current();

	bool start()
	{
		if(!ready_ || session_ || starter_.joinable())
			return false;
		if(internet_)
		{
			// Asks PSN for the console first
			starter_ = std::thread([this] {
				const LogScope scope{log};
				start_over_internet();
			});
			return true;
		}
		if(account_)
		{
			auto started = library_->play().start_on_cloud(player_, *title_, preferences_, {}, *this, *this);
			if(!started)
			{
				log_line('E', "session: cloud start refused (%d)", static_cast<int>(started.error().kind()));
				java_.quit(quit_stream_unknown, refusal_text(started.error()));
				return true;
			}
			session_ = std::move(started.value());
			live_ = session_.get();
			return true;
		}
		const auto console = library_->consoles().find(hardware_id_);
		if(!console)
			return false;
#ifdef CORE_DEMO
		auto started = demo_
			? library_->play().start_scripted(player_, play::Where::home, demo_->link(), preferences_, *this, *this)
			: library_->play().start_on_console(player_, console, preferences_, *this, *this);
#else
		auto started = library_->play().start_on_console(player_, console, preferences_, *this, *this);
#endif
		if(!started)
		{
			log_line('E', "session: start refused (%d)", static_cast<int>(started.error().kind()));
			return false;
		}
		session_ = std::move(started.value());
		live_ = session_.get();
		return true;
	}

	void stop(play::Leave how)
	{
		stopping_ = true;
		start_stop_.request_stop();
		if(auto *session = live_.load())
			session->leave(how);
	}
	void join()
	{
		if(starter_.joinable())
			starter_.join();
		if(session_)
			session_->wait_until_ended();
	}
	void set_window(ANativeWindow *window) { video_.set_window(window); }

	void set_controller(const controllers::ControllerState &state)
	{
		if(auto *session = live_.load())
			(void)session->controllers().send(controllers::SeatNumber::first(), state);
	}

	void set_login_pin(const std::string &pin)
	{
		auto code = play::AccessCode::parse(pin);
		if(!code)
			java_.login_pin(true); // not four digits: ask again
		else if(auto *session = live_.load())
			(void)session->login_pin().submit(std::move(*code));
	}

	/// From the thread that also deletes the session. False when it cannot be turned on.
	bool set_microphone(bool on)
	{
		if(!on)
		{
			microphone_.stop();
			return true;
		}
		auto *session = live_.load();
		return session && microphone_.start(*session);
	}

	/// Mbit/s, packet loss 0..1, round trip in ms, frames rendered
	std::array<double, 4> stats() const
	{
		auto *session = live_.load();
		if(!session)
			return {};
		const auto link = session->statistics().link;
		return {static_cast<double>(link.video_metrics.throughput_bps) / 1e6, link.reception.loss_ratio,
			static_cast<double>(link.round_trip.smoothed_us) / 1e3, static_cast<double>(video_.frames_rendered())};
	}

private:
	VideoDecoder make_video()
	{
		const auto picture = account_ ? preferences_.picture.on_cloud(catalog::ServiceGeneration::ps5_cloud)
			: preferences_.picture.on_console(generation_);
		return VideoDecoder(static_cast<int32_t>(picture.width()), static_cast<int32_t>(picture.height()),
			picture.codec() != media::VideoCodec::h264, {
				.presented = [this] { if(auto *s = live_.load()) (void)s->video_presented(); },
				.need_keyframe = [this] { if(auto *s = live_.load()) (void)s->request_keyframe(); },
				.rejected = [this](int cause) { if(auto *s = live_.load()) s->video_rejected(0, cause); }});
	}

	/// What the stock platform lacks on Android for PSN
	struct Internet
	{
		Internet(platform::DefaultPlatform &stock, std::vector<std::byte> certificates)
			: http(stock.http(), certificates), websocket(stock.websocket(), std::move(certificates)), network(stock.network(), stock.clock()),
			factory(platform::PlatformProviders{
				.threading = &stock.threading(), .clock = &stock.clock(), .wall_clock = &stock.wall_clock(),
				.random = &stock.random(), .network = &network, .crypto = &stock.crypto(), .http = &http,
				.websocket = &websocket, .diagnostics = &stock.log(),
				.gateway = stock.factory().supplies(platform::PlatformCapability::gateway_mapping) ? &stock.factory().gateway() : nullptr}) {}

		HttpWithCertificates http;
		WebSocketWithCertificates websocket;
		DefaultRouteNetwork network;
		platform::DefaultPlatformFactory factory;
	};

	bool prepare(InternetRequest request)
	{
		namespace users = libchiaking::users;
		// The core gets the Remote Play token only. The app keeps the refresh token and hands over a fresh one each
		// time. Everything else the core could ask PSN for needs an NPSSO, which this sign-in does not have.
		users::SavedSignIn sign_in{request.account, "player", users::Npsso{std::string_view{"none"}}};
		sign_in.remote_play.emplace(users::SavedSignIn::RemotePlayAccess{
			libchiaking::users::BearerToken{std::string_view{request.token}}, request.token_expires_at});
		std::ranges::fill(request.token, '\0');
		if(!credentials_.save(sign_in)
			|| !saved_consoles_.save(consoles::SavedConsole{hardware_id_, request.firmware, consoles::ConsoleName::of(generation_)})
			|| !saved_consoles_.save(consoles::SavedPairing{request.account, hardware_id_, std::move(request.keys), request.device_uid}))
			return false;
		auto opened = libchiaking::ChiakiNg::open(internet_->factory, {credentials_, saved_consoles_, datacenters_, nullptr, records_});
		if(!opened)
			return false;
		library_.emplace(std::move(opened.value()));
		const auto back = library_->users().welcome_back();
		if(!back || back->users.size() != 1 || !library_->consoles().remember_saved())
		{
			log_line('E', "session: the PSN sign-in could not be used");
			return false;
		}
		player_ = back->users.front();
		return true;
	}

	void start_over_internet()
	{
		const auto console = library_->consoles().find(hardware_id_);
		if(!console)
		{
			java_.quit(quit_stream_unknown, "The console is not known.");
			return;
		}
		auto started = library_->play().start_over_internet(player_, console, preferences_, *this, *this, start_stop_.token());
		if(!started)
		{
			const auto kind = started.error().kind();
			log_line('E', "session: start over PSN refused (%d)", static_cast<int>(kind));
			java_.quit(stopping_ ? quit_stopped : quit_stream_unknown, stopping_ ? "" : internet_refusal_text(kind));
			return;
		}
		session_ = std::move(started.value());
		live_ = session_.get();
		if(stopping_)
			session_->leave();
	}

	static const char *internet_refusal_text(play::StartRefusal::Kind kind)
	{
		using enum play::StartRefusal::Kind;
		switch(kind)
		{
			case not_paired: return "PSN does not list this console for your account.";
			case remote_play_disabled: return "Remote Play is turned off on the console.";
			case sign_in_expired:
			case needs_psn_sign_in: return "PSN did not accept the sign-in. Sign in to PSN again in the settings.";
			case console_unreachable: return "PSN could not be reached.";
			default: return "The connection over PSN could not be started.";
		}
	}

	bool prepare(Request request)
	{
		const auto generation = request.firmware.generation();
#ifdef CORE_DEMO
		if(request.host.starts_with("demo:"))
		{
			demo_ = std::make_unique<Demo>(stock_.threading(), stock_.clock(), request.host.substr(5));
			request.host = "192.0.2.1";
		}
#endif
		auto host = consoles::Host::create(request.host, generation);
		if(!host)
		{
			log_line('E', "session: address not usable");
			return false;
		}
		// The app keeps the registration; the core gets it for this session only. A home player
		// needs no PSN account, the id just ties the player to the pairing.
		const libchiaking::AccountId account{1};
		if(!saved_consoles_.save(consoles::SavedConsole{hardware_id_, request.firmware,
				consoles::ConsoleName::of(generation), std::move(host.value())})
			|| !saved_consoles_.save(consoles::SavedPairing{account, hardware_id_, std::move(request.keys)}))
			return false;
		auto opened = libchiaking::ChiakiNg::open(stock_.factory(),
			{credentials_, saved_consoles_, datacenters_, nullptr, records_});
		if(!opened)
			return false;
		library_.emplace(std::move(opened.value()));
		auto player = library_->users().add_home_user(account, "player");
		if(!player || !library_->consoles().remember_saved())
			return false;
		player_ = std::move(player.value());
		return true;
	}

	void start_log_thread()
	{
		log_thread_ = std::thread([this] {
			const LogScope scope{log};
			auto &platform = account_ ? account_->stock() : stock_;
			while(!log_stop_)
			{
				log_drain(platform);
				std::this_thread::sleep_for(std::chrono::milliseconds(50));
			}
			log_drain(platform);
		});
	}

	// MediaSink, on the session's thread
	void on_stream_description(const media::StreamDescription &description) override
	{
		audio_.push({.kind = media::AudioUnit::Kind::format, .format = description.audio});
		if(description.picture)
			log_line('I', "session: granted %ux%u at %u fps, codec %d", description.picture->width, description.picture->height,
				description.picture->max_fps, static_cast<int>(description.picture->codec));
	}
	media::VideoResult on_video(const media::VideoUnit &unit) override
	{
		bool kept = true;
		if(unit.profile_changed())
			kept = video_.set_header(unit.profile_header());
		if(unit.frame().profile_header())
			kept = video_.set_header(unit.frame().bytes()) && kept;
		else
			kept = video_.submit(unit.frame().bytes()) && kept;
		if(!kept)
			return {.verdict = media::VideoVerdict::dropped};
		return {};
	}
	void on_video_gap() override {}
	media::AudioResult on_audio(const media::AudioUnit &unit) override
	{
		audio_.push(unit);
		return {};
	}
	void on_feedback(const controllers::ControllerFeedback &feedback) override
	{
		if(const auto *rumble = feedback.get<controllers::Rumble>())
			java_.rumble(rumble->left, rumble->right);
		else if(const auto *haptics = feedback.get<controllers::HapticAudio>())
		{
			if(const auto strength = haptics_.add(haptics->pcm))
				java_.rumble(strength->first, strength->second);
		}
		else if(const auto *light = feedback.get<controllers::Lightbar>())
			java_.led(light->colour.red, light->colour.green, light->colour.blue);
		else if(const auto *leds = feedback.get<controllers::PlayerLeds>())
			java_.player(leds->player);
	}

	// SessionEvents, on the session's thread
	void on_state(play::SessionState state) override
	{
		if(state == play::SessionState::playing)
			java_.connected();
	}
	void on_connect_progress(const play::ConnectProgress &progress) override
	{
		if(progress.step == last_step_ && progress.attempt == last_attempt_)
			return;
		last_step_ = progress.step;
		last_attempt_ = progress.attempt;
		const char *text = internet_ ? internet_status_text(progress.step) : status_text(progress.step);
		if(!text)
			return;
		// The core starts over by itself: say so, as the steps begin again
		if(progress.attempt > 1)
			java_.status((std::string{text} + "\nTry " + std::to_string(progress.attempt)).c_str());
		else
			java_.status(text);
	}
	void on_launch_progress(const play::LaunchProgress &progress) override
	{
		auto text = status_text(progress);
		if(text == last_launch_status_)
			return;
		java_.status(text.c_str());
		last_launch_status_ = std::move(text);
	}
	void on_datacenter_chosen(const play::DatacenterChoice &choice) override
	{
		log_line('I', "session: server in %s", choice.name().text().c_str());
	}
	void on_play_time_left(std::chrono::minutes left, play::PlayTimeLimit) override
	{
		log_line('I', "session: %d minutes left to play", static_cast<int>(left.count()));
	}
	void on_login_pin_needed(bool incorrect) override { java_.login_pin(incorrect); }
	void on_ended(const play::Outcome &outcome) override
	{
		const LogScope scope{log};
		std::string detail;
		if(outcome.quit())
			detail = outcome.quit()->text();
		if(detail.empty() && outcome.reason())
			detail = outcome.reason()->detail();
		if(const auto *refused = outcome.launch_refused())
			detail = refusal_text(*refused);
		// StreamSession tries once more after this one, with the words of chiaki-jni.c
		if(internet_ && outcome.reason() && outcome.reason()->step() == play::EndReason::Step::account_session_start)
			detail = "PSN connection failed while starting the session on the console" + (detail.empty() ? "" : ": " + detail);
		log_line('I', "session: ended (ending %d, cause %d) %s", static_cast<int>(outcome.ending()),
			outcome.cause() ? static_cast<int>(*outcome.cause()) : -1, detail.c_str());
		java_.quit(quit_reason(outcome), detail);
	}

	JavaEvents java_;
	HapticsRumble haptics_;
	/// Set for a stream from the cloud, with the game
	const std::shared_ptr<CloudAccount> account_;
	const std::optional<catalog::ProductId> title_;
	const play::Preferences preferences_;
	const consoles::Generation generation_;
	const consoles::HardwareId hardware_id_;
	platform::DefaultPlatform stock_;
	libchiaking::testing::InMemoryCredentialStore credentials_;
	libchiaking::testing::InMemoryConsoleStore saved_consoles_;
	libchiaking::testing::InMemoryRecordStore records_;
	NoDatacenters datacenters_;
	/// Set for a console over PSN
	const std::unique_ptr<Internet> internet_;
#ifdef CORE_DEMO
	std::unique_ptr<Demo> demo_;
#endif
	std::optional<libchiaking::ChiakiNg> library_;
	std::shared_ptr<libchiaking::users::PsUser> player_;
	std::atomic<play::Session *> live_{nullptr};
	AudioPlayer audio_;
	MicrophoneInput microphone_;
	VideoDecoder video_;
	std::optional<play::ConnectStep> last_step_;
	uint32_t last_attempt_ = 1;
	std::string last_launch_status_;
	/// Written once by start(), or by starter_. Others use live_, which is set after it.
	std::shared_ptr<play::Session> session_;
	std::thread starter_;
	platform::StopSource start_stop_;
	std::atomic<bool> stopping_{false};
	std::atomic<bool> log_stop_{false};
	std::thread log_thread_;
	bool ready_ = false;
};

static std::optional<consoles::Firmware> firmware_from(jint target)
{
	using Family = consoles::Firmware::Family;
	switch(target)
	{
		case 800: return consoles::Firmware{Family::ps4_8};
		case 900: return consoles::Firmware{Family::ps4_9};
		case 1000: return consoles::Firmware{Family::ps4_10};
		case 1000100: return consoles::Firmware{Family::ps5_1};
		default: return std::nullopt;
	}
}

static std::optional<play::PictureRequest> picture_from(jint height, jint fps, jint bitrate, jint codec)
{
	return play::PictureRequest::create(static_cast<uint32_t>(height), static_cast<uint32_t>(fps), static_cast<uint32_t>(bitrate),
		codec == 2 ? media::VideoCodec::h265_hdr : codec == 1 ? media::VideoCodec::h265 : media::VideoCodec::h264);
}

static play::ControlsRequest controls_for(jint haptics_percent)
{
	return {haptics_percent > 0 ? play::ControllerChoice::dualsense : play::ControllerChoice::dualshock4,
		play::FeedbackStyle::standard, false};
}

static CoreSession *self(jlong ptr) { return reinterpret_cast<CoreSession *>(ptr); }

extern "C" {

JNIEXPORT jint JNI_OnLoad(JavaVM *java_vm, void *)
{
	vm = java_vm;
	return JNI_VERSION_1_6;
}

#define JNI_FCN(name) Java_com_metallic_chiaki_lib_CoreNative_##name

/// Returns 0 when the session cannot be created.
JNIEXPORT jlong JNICALL JNI_FCN(create)(JNIEnv *env, jclass, jobject java_session, jstring log_file, jboolean verbose,
	jstring host, jbyteArray mac, jint target, jint key_type, jbyteArray regist_key, jbyteArray rp_key,
	jint height, jint fps, jint bitrate, jint codec, jint haptics_percent)
{
	const int log = log_open(log_file ? string_from(env, log_file).c_str() : nullptr, verbose);
	const auto mac_bytes = bytes_from<consoles::HardwareId::size>(env, mac);
	const auto regist_bytes = bytes_from<consoles::PairingKeys::registration_key_size>(env, regist_key);
	const auto rp_bytes = bytes_from<consoles::PairingKeys::remote_play_key_size>(env, rp_key);
	const auto firmware = firmware_from(target);
	const auto hardware_id = mac_bytes ? consoles::HardwareId::from_bytes(*mac_bytes) : std::nullopt;
	auto keys = regist_bytes && rp_bytes
		? consoles::PairingKeys::create(*regist_bytes, *rp_bytes, static_cast<uint32_t>(key_type)) : std::nullopt;
	const auto picture = picture_from(height, fps, bitrate, codec);
	if(!firmware || !hardware_id || !keys || !picture)
	{
		log_line('E', "session: invalid request (console type %d, id %d, keys %d, picture %d)",
			firmware.has_value(), hardware_id.has_value(), keys.has_value(), picture.has_value());
		log_close(log);
		return 0;
	}
	play::Preferences preferences;
	preferences.picture = *picture;
	preferences.controls = controls_for(haptics_percent);
	preferences.reconnect_after_drop = false; // the app reconnects (AutoReconnect)
	auto session = std::make_unique<CoreSession>(env, java_session,
		Request{string_from(env, host), *hardware_id, *firmware, std::move(*keys), preferences, haptics_percent});
	if(!session->ready())
	{
		session.reset();
		log_close(log);
		return 0;
	}
	log_line('I', "session: chiaki-ng-core engine, %dp%d %d kbit/s codec %d", height, fps, bitrate, codec);
	return reinterpret_cast<jlong>(session.release());
}

/// A console over PSN. token: the app's PSN access token, valid until expires_at_ms. account_id: 8 bytes, little endian.
/// duid: the console's PSN device id in hex. Returns 0 when it cannot be created.
JNIEXPORT jlong JNICALL JNI_FCN(createPsn)(JNIEnv *env, jclass, jobject java_session, jstring log_file, jboolean verbose,
	jstring token, jlong expires_at_ms, jbyteArray account_id, jstring duid, jstring ca_file, jbyteArray mac, jint target,
	jint key_type, jbyteArray regist_key, jbyteArray rp_key, jint height, jint fps, jint bitrate, jint codec, jint haptics_percent)
{
	const int log = log_open(log_file ? string_from(env, log_file).c_str() : nullptr, verbose);
	const auto mac_bytes = bytes_from<consoles::HardwareId::size>(env, mac);
	const auto regist_bytes = bytes_from<consoles::PairingKeys::registration_key_size>(env, regist_key);
	const auto rp_bytes = bytes_from<consoles::PairingKeys::remote_play_key_size>(env, rp_key);
	const auto account_bytes = bytes_from<8>(env, account_id);
	const auto firmware = firmware_from(target);
	const auto hardware_id = mac_bytes ? consoles::HardwareId::from_bytes(*mac_bytes) : std::nullopt;
	auto keys = regist_bytes && rp_bytes
		? consoles::PairingKeys::create(*regist_bytes, *rp_bytes, static_cast<uint32_t>(key_type)) : std::nullopt;
	const auto device_uid = consoles::DeviceUid::parse(string_from(env, duid));
	const auto picture = picture_from(height, fps, bitrate, codec);
	auto certificates = read_file(string_from(env, ca_file));
	if(!firmware || !hardware_id || !keys || !picture || !account_bytes || !device_uid || certificates.empty())
	{
		log_line('E', "session: invalid PSN request (console type %d, id %d, keys %d, picture %d, account %d, device %d, certificates %d)",
			firmware.has_value(), hardware_id.has_value(), keys.has_value(), picture.has_value(), account_bytes.has_value(),
			device_uid.has_value(), !certificates.empty());
		log_close(log);
		return 0;
	}
	uint64_t account = 0;
	for(size_t i = 0; i < account_bytes->size(); i++)
		account |= std::to_integer<uint64_t>((*account_bytes)[i]) << (8 * i);
	play::Preferences preferences;
	preferences.picture = *picture;
	preferences.controls = controls_for(haptics_percent);
	preferences.reconnect_after_drop = false; // the app reconnects (AutoReconnect)
	auto session = std::make_unique<CoreSession>(env, java_session, InternetRequest{string_from(env, token),
		std::chrono::system_clock::time_point{std::chrono::milliseconds{expires_at_ms}}, libchiaking::AccountId{account}, *device_uid,
		*hardware_id, *firmware, std::move(*keys), std::move(certificates), preferences, haptics_percent});
	if(!session->ready())
	{
		session.reset();
		log_close(log);
		return 0;
	}
	log_line('I', "session: chiaki-ng-core engine, over PSN, %dp%d %d kbit/s codec %d", height, fps, bitrate, codec);
	return reinterpret_cast<jlong>(session.release());
}

/// A stream of a game from the cloud, with the account of cloudOpen(). Returns 0 when it cannot be created.
JNIEXPORT jlong JNICALL JNI_FCN(createCloud)(JNIEnv *env, jclass, jobject java_session, jstring log_file, jboolean verbose,
	jstring product_id, jint height, jint fps, jint bitrate, jint codec, jint haptics_percent)
{
	const int log = log_open(log_file ? string_from(env, log_file).c_str() : nullptr, verbose);
	auto account = CloudAccount::current();
	const auto title = catalog::ProductId::parse(string_from(env, product_id));
	const auto picture = picture_from(height, fps, bitrate, codec);
	if(!account || !title || !picture)
	{
		log_line('E', "session: invalid cloud request (account %d, game %d, picture %d)", account != nullptr, title.has_value(), picture.has_value());
		log_close(log);
		return 0;
	}
	play::Preferences preferences;
	preferences.picture = *picture;
	preferences.controls = controls_for(haptics_percent);
	// A new connection of the app's would be a new server; the core can go back to this one.
	preferences.reconnect_after_drop = true;
	auto session = std::make_unique<CoreSession>(env, java_session,
		CloudRequest{std::move(account), *title, preferences, haptics_percent});
	log_line('I', "session: chiaki-ng-core engine, cloud, %dp%d %d kbit/s codec %d", height, fps, bitrate, codec);
	return reinterpret_cast<jlong>(session.release());
}

JNIEXPORT void JNICALL JNI_FCN(free)(JNIEnv *, jclass, jlong ptr)
{
	const int log = self(ptr)->log;
	const LogScope scope{log};
	delete self(ptr);
	log_close(log);
}

JNIEXPORT jboolean JNICALL JNI_FCN(start)(JNIEnv *, jclass, jlong ptr) { return self(ptr)->start(); }

JNIEXPORT void JNICALL JNI_FCN(stop)(JNIEnv *, jclass, jlong ptr, jboolean rest)
{
	self(ptr)->stop(rest ? play::Leave::rest_console : play::Leave::disconnect);
}

JNIEXPORT void JNICALL JNI_FCN(join)(JNIEnv *, jclass, jlong ptr) { self(ptr)->join(); }

JNIEXPORT void JNICALL JNI_FCN(setSurface)(JNIEnv *env, jclass, jlong ptr, jobject surface)
{
	self(ptr)->set_window(surface ? ANativeWindow_fromSurface(env, surface) : nullptr);
}

/// ints: buttons, l2, r2, left x/y, right x/y, then id, x, y per touch. motion: gyro, accel, orientation.
JNIEXPORT void JNICALL JNI_FCN(setController)(JNIEnv *env, jclass, jlong ptr, jintArray ints, jfloatArray motion)
{
	std::array<jint, 13> v;
	std::array<jfloat, 10> m;
	env->GetIntArrayRegion(ints, 0, v.size(), v.data());
	env->GetFloatArrayRegion(motion, 0, m.size(), m.data());
	if(env->ExceptionCheck())
		return;
	controllers::ControllerState state;
	state.buttons = static_cast<uint32_t>(v[0]) & controllers::ControllerState::button_mask;
	state.l2 = static_cast<uint8_t>(v[1]);
	state.r2 = static_cast<uint8_t>(v[2]);
	state.left_x = static_cast<int16_t>(v[3]);
	state.left_y = static_cast<int16_t>(v[4]);
	state.right_x = static_cast<int16_t>(v[5]);
	state.right_y = static_cast<int16_t>(v[6]);
	for(size_t i = 0; i < 2; i++)
		state.touches[i] = {.id = static_cast<int8_t>(v[7 + i * 3]), .x = static_cast<uint16_t>(v[8 + i * 3]),
			.y = static_cast<uint16_t>(v[9 + i * 3])};
	state.gyro_x = m[0], state.gyro_y = m[1], state.gyro_z = m[2];
	state.accel_x = m[3], state.accel_y = m[4], state.accel_z = m[5];
	state.orient_x = m[6], state.orient_y = m[7], state.orient_z = m[8], state.orient_w = m[9];
	self(ptr)->set_controller(state);
}

JNIEXPORT void JNICALL JNI_FCN(setLoginPin)(JNIEnv *env, jclass, jlong ptr, jstring pin)
{
	self(ptr)->set_login_pin(string_from(env, pin));
}

JNIEXPORT jboolean JNICALL JNI_FCN(setMicrophone)(JNIEnv *, jclass, jlong ptr, jboolean on) { return self(ptr)->set_microphone(on); }

JNIEXPORT jdoubleArray JNICALL JNI_FCN(stats)(JNIEnv *env, jclass, jlong ptr)
{
	const auto stats = self(ptr)->stats();
	jdoubleArray result = env->NewDoubleArray(stats.size());
	env->SetDoubleArrayRegion(result, 0, stats.size(), stats.data());
	return result;
}

JNIEXPORT void JNICALL JNI_FCN(logInfo)(JNIEnv *env, jclass, jstring text)
{
	log_line('I', "%s", string_from(env, text).c_str());
}

}
