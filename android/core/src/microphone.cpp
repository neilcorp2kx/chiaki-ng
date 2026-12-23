// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include "microphone.hpp"
#include "log.hpp"

#include <algorithm>
#include <array>
#include <chrono>
#include <cstdlib>
#include <utility>

using namespace libchiaking;
using Encoder = media::MicrophoneEncoder;

std::shared_ptr<oboe::AudioStream> MicrophoneInput::open()
{
	std::shared_ptr<oboe::AudioStream> stream;
	oboe::AudioStreamBuilder builder;
	builder.setDirection(oboe::Direction::Input)
		// Not the low latency mode: Android adds no echo cancellation to its fastest path (MMAP).
		->setPerformanceMode(oboe::PerformanceMode::None)
		->setSharingMode(oboe::SharingMode::Shared)
		->setFormat(oboe::AudioFormat::I16)
		->setFormatConversionAllowed(true)
		->setChannelCount(oboe::ChannelCount::Mono)
		->setChannelConversionAllowed(true)
		->setSampleRate(static_cast<int>(Encoder::sample_rate))
		->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
		// The device's echo cancellation and noise suppression: the speaker plays the game next to the microphone.
		->setInputPreset(oboe::InputPreset::VoiceCommunication);
	auto result = builder.openStream(stream);
	if(result == oboe::Result::OK)
		result = stream->requestStart();
	if(result == oboe::Result::OK)
		return stream;
	log_line('E', "microphone: input failed: %s", oboe::convertToText(result));
	if(stream)
		stream->close();
	return nullptr;
}

bool MicrophoneInput::start(play::Session &session)
{
	stop();
	auto &microphone = session.microphone();
	auto encoder = Encoder::create();
	if(!encoder)
	{
		log_line('E', "microphone: no encoder");
		return false;
	}
	auto stream = open();
	if(!stream)
		return false;
	// The console is told once per session that there is a microphone.
	const auto connected = microphone.latest();
	if((!connected || microphone.state(*connected) == play::Microphone::ConnectState::rejected) && !microphone.connect())
	{
		log_line('E', "microphone: the session does not take it");
		stream->close();
		return false;
	}
	if(!microphone.set_muted(false))
	{
		log_line('E', "microphone: the session does not unmute it");
		stream->close();
		return false;
	}
	microphone_ = &microphone;
	stop_ = false;
	thread_ = std::thread([this, log = log_current(), stream = std::move(stream), encoder = std::move(encoder.value())]() mutable {
		const LogScope scope{log};
		run(std::move(stream), std::move(encoder));
	});
	log_line('I', "microphone: on");
	return true;
}

void MicrophoneInput::stop()
{
	if(!thread_.joinable())
		return;
	stop_ = true;
	thread_.join();
	(void)microphone_->set_muted(true); // refused once the session has ended
	const auto sent = microphone_->statistics();
	log_line('I', "microphone: off, %llu frames sent, %llu dropped, %llu failed", static_cast<unsigned long long>(sent.frames_sent),
		static_cast<unsigned long long>(sent.frames_dropped), static_cast<unsigned long long>(sent.send_failures));
	microphone_ = nullptr;
}

void MicrophoneInput::run(std::shared_ptr<oboe::AudioStream> stream, Encoder encoder)
{
	std::array<int16_t, Encoder::samples_per_frame> mono;
	std::array<int16_t, Encoder::samples_per_frame * Encoder::channels> stereo;
	size_t filled = 0;
	int loudest = 0;
	while(!stop_)
	{
		if(!stream)
		{
			std::this_thread::sleep_for(std::chrono::milliseconds(200));
			if(!stop_)
				stream = open();
			continue;
		}
		const auto read = stream->read(mono.data() + filled, static_cast<int32_t>(mono.size() - filled), 20 * oboe::kNanosPerMillisecond);
		if(!read)
		{
			// The input goes away when the audio route changes (headphones, Bluetooth): open it again.
			log_line('I', "microphone: input lost (%s), opening again", oboe::convertToText(read.error()));
			stream->close();
			stream.reset();
			filled = 0;
			continue;
		}
		filled += static_cast<size_t>(read.value());
		if(filled < mono.size())
			continue;
		filled = 0;
		// Phone microphones are mono, the console expects stereo.
		for(size_t i = 0; i < mono.size(); i++)
		{
			stereo[2 * i] = stereo[2 * i + 1] = mono[i];
			loudest = std::max(loudest, std::abs(static_cast<int>(mono[i])));
		}
		const auto frame = encoder.encode(stereo);
		if(!frame)
			continue;
		if(const auto pushed = microphone_->push(frame.value()); !pushed && pushed.error() == play::InputRefusal::not_running)
			break; // the session has ended: do not keep recording
	}
	if(stream)
		stream->close();
	// Tells a silent input from a console that does not play it
	log_line('I', "microphone: loudest sample %d of 32767", loudest);
}
