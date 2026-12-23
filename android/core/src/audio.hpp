// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <libchiaking/detail/media/audio_decoder.hpp>
#include <libchiaking/detail/media/media_sink.hpp>

#include <oboe/Oboe.h>

#include <atomic>
#include <condition_variable>
#include <deque>
#include <memory>
#include <mutex>
#include <optional>
#include <thread>
#include <vector>

/// Decodes the game audio on its own thread and plays it through Oboe.
class AudioPlayer : private oboe::AudioStreamCallback
{
public:
	AudioPlayer();
	~AudioPlayer();
	AudioPlayer(const AudioPlayer &) = delete;
	AudioPlayer &operator=(const AudioPlayer &) = delete;

	void push(const libchiaking::media::AudioUnit &unit);

private:
	static constexpr size_t max_queued = 64;
	// Keep the delay bounded: after a network burst the buffer would otherwise stay full.
	static constexpr size_t max_buffered_ms = 80;
	static constexpr size_t target_buffered_ms = 40;
	static constexpr size_t ring_samples = 1 << 16;

	void run();
	void play(const libchiaking::media::AudioUnit &unit);
	bool open(const libchiaking::media::AudioFormat &format, bool raw_pcm);
	void write(std::span<const int16_t> pcm);
	oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream, void *data, int32_t frames) override;

	std::mutex mutex_;
	std::condition_variable cond_;
	std::deque<libchiaking::media::AudioUnit> queue_;
	bool stop_ = false;

	// Decoder thread only
	std::optional<libchiaking::media::AudioDecoder> decoder_;
	libchiaking::media::AudioFormat format_{};
	bool raw_pcm_ = false;
	oboe::ManagedStream stream_;

	// Single producer (decoder thread), single consumer (audio callback)
	std::vector<int16_t> ring_ = std::vector<int16_t>(ring_samples);
	std::atomic<size_t> written_{0}, read_{0};
	std::atomic<size_t> samples_per_ms_{96};

	std::thread thread_;
};
