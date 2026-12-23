// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include "audio.hpp"
#include "log.hpp"

#include <algorithm>

using namespace libchiaking;

AudioPlayer::AudioPlayer() : thread_([this] { run(); }) {}

AudioPlayer::~AudioPlayer()
{
	{
		const std::lock_guard lock(mutex_);
		stop_ = true;
	}
	cond_.notify_all();
	thread_.join();
	stream_ = nullptr; // closes it
}

void AudioPlayer::push(const media::AudioUnit &unit)
{
	// Party voice and the controller speaker are separate streams; not played yet.
	if(unit.voice || unit.controller_speaker)
		return;
	{
		const std::lock_guard lock(mutex_);
		if(queue_.size() >= max_queued)
			queue_.pop_front();
		queue_.push_back(unit);
	}
	cond_.notify_one();
}

void AudioPlayer::run()
{
	while(true)
	{
		media::AudioUnit unit;
		{
			std::unique_lock lock(mutex_);
			cond_.wait(lock, [this] { return stop_ || !queue_.empty(); });
			if(stop_)
				return;
			unit = std::move(queue_.front());
			queue_.pop_front();
		}
		play(unit);
	}
}

void AudioPlayer::play(const media::AudioUnit &unit)
{
	if(!decoder_ || unit.format != format_ || unit.raw_pcm != raw_pcm_)
	{
		if(!open(unit.format, unit.raw_pcm))
			return;
	}
	if(unit.kind != media::AudioUnit::Kind::samples)
		return;
	auto pcm = unit.bytes.empty() ? decoder_->conceal() : decoder_->decode(unit.bytes);
	if(pcm)
		write(pcm.value());
}

bool AudioPlayer::open(const media::AudioFormat &format, bool raw_pcm)
{
	stream_ = nullptr; // closes it
	decoder_.reset();
	format_ = format;
	raw_pcm_ = raw_pcm;
	auto decoder = media::AudioDecoder::create(format, raw_pcm);
	if(!decoder)
	{
		log_line('E', "audio: no decoder for %u channels at %u Hz", format.channels, format.rate);
		return false;
	}
	decoder_.emplace(std::move(decoder.value()));
	read_ = 0;
	written_ = 0;
	samples_per_ms_ = decoder_->output_channels() * decoder_->sample_rate() / 1000;

	oboe::AudioStreamBuilder builder;
	builder.setDirection(oboe::Direction::Output)
		->setPerformanceMode(oboe::PerformanceMode::LowLatency)
		->setSharingMode(oboe::SharingMode::Exclusive)
		->setFormat(oboe::AudioFormat::I16)
		->setFormatConversionAllowed(true)
		->setUsage(oboe::Usage::Game)
		->setChannelCount(static_cast<int>(decoder_->output_channels()))
		->setSampleRate(static_cast<int>(decoder_->sample_rate()))
		->setCallback(this);
	auto result = builder.openManagedStream(stream_);
	if(result == oboe::Result::OK)
		result = stream_->requestStart();
	if(result != oboe::Result::OK)
	{
		log_line('E', "audio: output failed: %s", oboe::convertToText(result));
		stream_ = nullptr;
	}
	else
		log_line('I', "audio: %zu channels at %u Hz", decoder_->output_channels(), decoder_->sample_rate());
	return true;
}

void AudioPlayer::write(std::span<const int16_t> pcm)
{
	// The output goes away when the audio route changes (headphones, Bluetooth): open it again.
	if(stream_ && stream_->getState() == oboe::StreamState::Disconnected)
	{
		log_line('I', "audio: output disconnected, opening again");
		open(format_, raw_pcm_);
		return;
	}
	const size_t written = written_.load(std::memory_order_relaxed);
	const size_t room = ring_samples - (written - read_.load(std::memory_order_acquire));
	if(pcm.size() > room)
		return;
	for(size_t i = 0; i < pcm.size(); i++)
		ring_[(written + i) % ring_samples] = pcm[i];
	written_.store(written + pcm.size(), std::memory_order_release);
}

oboe::DataCallbackResult AudioPlayer::onAudioReady(oboe::AudioStream *stream, void *data, int32_t frames)
{
	auto *out = static_cast<int16_t *>(data);
	const auto channels = static_cast<size_t>(stream->getChannelCount());
	const size_t wanted = static_cast<size_t>(frames) * channels;
	size_t read = read_.load(std::memory_order_relaxed);
	const size_t written = written_.load(std::memory_order_acquire);
	const size_t per_ms = samples_per_ms_.load(std::memory_order_relaxed);
	if(written - read > max_buffered_ms * per_ms)
	{
		size_t drop = written - read - target_buffered_ms * per_ms;
		drop -= drop % channels;
		read += drop;
	}
	const size_t count = std::min(wanted, written - read);
	for(size_t i = 0; i < count; i++)
		out[i] = ring_[(read + i) % ring_samples];
	std::fill(out + count, out + wanted, int16_t{0});
	read_.store(read + count, std::memory_order_release);
	return oboe::DataCallbackResult::Continue;
}
