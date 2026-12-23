// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <atomic>
#include <chrono>
#include <cstddef>
#include <cstdint>
#include <deque>
#include <functional>
#include <mutex>
#include <condition_variable>
#include <span>
#include <thread>
#include <vector>

struct AMediaCodec;
struct ANativeWindow;

/// MediaCodec decoder that renders to a surface. submit() never waits for the codec: frames are
/// queued for an input thread, as the core's MediaSink::on_video() must not block.
class VideoDecoder
{
public:
	struct Hooks
	{
		std::function<void()> presented;
		std::function<void()> need_keyframe;
		std::function<void(int)> rejected;
	};

	VideoDecoder(int32_t width, int32_t height, bool hevc, Hooks hooks);
	~VideoDecoder();
	VideoDecoder(const VideoDecoder &) = delete;
	VideoDecoder &operator=(const VideoDecoder &) = delete;

	/// Takes ownership of window (may be null: decoding stops until there is a surface again).
	void set_window(ANativeWindow *window);
	/// Codec parameter sets, sent ahead of the frames that follow.
	/// Returns false when the queue was full and the frames in it were dropped.
	bool set_header(std::span<const std::byte> header);
	/// Returns false when the frame was dropped.
	bool submit(std::span<const std::byte> frame);
	uint64_t frames_rendered() const { return rendered_; }

private:
	static constexpr size_t max_queued = 16;

	bool open_locked(ANativeWindow *window);
	void close();
	void input_loop();
	void output_loop();
	bool queue_input(const std::vector<std::byte> &data);

	const int32_t width_, height_;
	const bool hevc_;
	const Hooks hooks_;
	std::mutex surface_mutex_; // serializes set_window()
	AMediaCodec *codec_ = nullptr;
	ANativeWindow *window_ = nullptr;
	std::thread input_thread_, output_thread_;
	std::atomic<bool> running_{false};
	std::atomic<uint64_t> rendered_{0};

	std::mutex queue_mutex_;
	std::condition_variable queue_cond_;
	std::deque<std::vector<std::byte>> queue_;
	std::vector<std::byte> header_;
};
