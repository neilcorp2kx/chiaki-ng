// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include "demo.hpp"
#include "log.hpp"

#include <array>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <vector>

using namespace libchiaking;

Demo::Demo(platform::ThreadingProvider &threading, const platform::ClockProvider &clock, const std::string &path)
	: link_(threading, clock), thread_([this, path] { run(path); }) {}

Demo::~Demo()
{
	stop_ = true;
	thread_.join();
}

void Demo::run(const std::string &path)
{
	std::vector<std::byte> header;
	std::vector<std::vector<std::byte>> video, audio;
	std::FILE *file = std::fopen(path.c_str(), "rb");
	std::array<uint32_t, 2> record;
	while(file && std::fread(record.data(), sizeof(record), 1, file) == 1)
	{
		std::vector<std::byte> bytes(record[1]);
		if(std::fread(bytes.data(), 1, bytes.size(), file) != bytes.size())
			break;
		if(record[0] == 0)
			header = std::move(bytes);
		else
			(record[0] == 1 ? video : audio).push_back(std::move(bytes));
	}
	if(file)
		std::fclose(file);
	log_line('I', "demo: %zu video frames, %zu audio packets", video.size(), audio.size());
	if(video.empty() || audio.empty())
		return;

	media::StreamDescription description;
	description.audio = {.channels = 2, .bits = 16, .rate = 48000, .frame_size = 480};
	description.profiles.push_back({.width = 1280, .height = 720, .header = header});
	link_.progress(play::ConnectStep::requesting_session);
	link_.progress(play::ConnectStep::starting_stream);
	// Like a console: an instant connection hides what goes wrong while the app is still connecting
	for(int i = 0; i < 15 && !stop_; i++)
		std::this_thread::sleep_for(std::chrono::milliseconds(100));
	link_.connect();
	link_.describe(description);

	const auto start = std::chrono::steady_clock::now();
	for(size_t tick = 0, sent_audio = 0; !stop_; tick++)
	{
		media::VideoFrame::Facts facts;
		facts.bytes = video[tick % video.size()];
		facts.frame_index = static_cast<uint16_t>(tick);
		link_.show(media::VideoFrame{std::move(facts)});
		for(; sent_audio < tick * 100 / 60; sent_audio++)
			link_.sound({.bytes = audio[sent_audio % audio.size()]}); // like a console: no format, that is in the description
		if(tick % 60 == 0)
			link_.feed_back({.fact = controllers::Rumble{static_cast<uint8_t>(tick % 120 ? 0 : 200), 0}});
		std::this_thread::sleep_until(start + std::chrono::microseconds((tick + 1) * 1'000'000 / 60));
	}
}
