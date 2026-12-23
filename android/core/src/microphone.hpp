// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <libchiaking/play.hpp>

#include <oboe/Oboe.h>

#include <atomic>
#include <memory>
#include <thread>

/// Records the microphone through Oboe on its own thread and sends it to the console.
/// Used from one thread, except that the session may end at any time.
class MicrophoneInput
{
public:
	MicrophoneInput() = default;
	~MicrophoneInput() { stop(); }
	MicrophoneInput(const MicrophoneInput &) = delete;
	MicrophoneInput &operator=(const MicrophoneInput &) = delete;

	/// session must stay valid until stop(). False when nothing can be recorded or the session does not take it.
	bool start(libchiaking::play::Session &session);
	void stop();

private:
	static std::shared_ptr<oboe::AudioStream> open();
	void run(std::shared_ptr<oboe::AudioStream> stream, libchiaking::media::MicrophoneEncoder encoder);

	libchiaking::play::Microphone *microphone_ = nullptr;
	std::atomic<bool> stop_{false};
	std::thread thread_;
};
