// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <libchiaking/detail/media/audio_decoder.hpp>
#include <libchiaking/detail/media/media_sink.hpp>

#include <oboe/Oboe.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <deque>
#include <memory>
#include <mutex>
#include <optional>
#include <span>
#include <thread>
#include <vector>

/// Decodes the game audio on its own thread and plays it through Oboe.
class AudioPlayer
{
public:
	AudioPlayer();
	~AudioPlayer();
	AudioPlayer(const AudioPlayer &) = delete;
	AudioPlayer &operator=(const AudioPlayer &) = delete;

	/// Only units of kind format say how the samples after them are encoded.
	void push(const libchiaking::media::AudioUnit &unit);

private:
	static constexpr size_t max_queued = 64;

	/// What Oboe's own threads use. The stream shares ownership, so it outlives their callbacks.
	class Output : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback
	{
	public:
		explicit Output(size_t samples_per_ms) : samples_per_ms_(samples_per_ms) {}
		void write(std::span<const int16_t> pcm);
		/// The output closed itself, for example because the audio route changed.
		bool lost() const { return lost_; }

	private:
		// Keep the delay bounded: after a network burst the buffer would otherwise stay full.
		static constexpr size_t max_buffered_ms = 80;
		static constexpr size_t target_buffered_ms = 40;
		static constexpr size_t ring_samples = 1 << 16;

		oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream, void *data, int32_t frames) override;
		void onErrorAfterClose(oboe::AudioStream *, oboe::Result) override { lost_ = true; }

		const size_t samples_per_ms_;
		// Single producer (decoder thread), single consumer (audio callback)
		std::vector<int16_t> ring_ = std::vector<int16_t>(ring_samples);
		std::atomic<size_t> written_{0}, read_{0};
		std::atomic<bool> lost_{false};
	};

	void run();
	void play(const libchiaking::media::AudioUnit &unit);
	bool open(const libchiaking::media::AudioFormat &format, bool raw_pcm);
	void open_output();
	void close_output();

	std::mutex mutex_;
	std::condition_variable cond_;
	std::deque<libchiaking::media::AudioUnit> queue_;
	bool stop_ = false;

	// Decoder thread only
	std::optional<libchiaking::media::AudioDecoder> decoder_;
	libchiaking::media::AudioFormat format_{};
	bool raw_pcm_ = false;
	std::shared_ptr<Output> output_;
	std::shared_ptr<oboe::AudioStream> stream_;
	std::chrono::steady_clock::time_point output_tried_{};

	std::thread thread_;
};
