// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <libchiaking/testing/play/scripted_link.hpp>

#include <atomic>
#include <string>
#include <thread>

/// Test builds only: a stream without a console. Loops a clip through the session, so that the
/// app's own video, audio and rumble code runs. The file is a list of records, each a
/// little-endian uint32 kind (0 codec header, 1 video frame, 2 Opus packet), a uint32 size and
/// the bytes; 60 video frames and 100 Opus packets (48 kHz stereo, 10 ms) per second.
class Demo
{
public:
	Demo(libchiaking::platform::ThreadingProvider &threading, const libchiaking::platform::ClockProvider &clock, const std::string &path);
	~Demo();
	libchiaking::play::testing::ScriptedLink &link() { return link_; }

private:
	void run(const std::string &path);
	libchiaking::play::testing::ScriptedLink link_;
	std::atomic<bool> stop_{false};
	std::thread thread_;
};
