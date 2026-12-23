// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include "video.hpp"
#include "log.hpp"

#include <android/native_window.h>
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaFormat.h>

#include <algorithm>
#include <cstring>
#include <utility>

static constexpr int64_t codec_wait_us = 10'000;

VideoDecoder::VideoDecoder(int32_t width, int32_t height, bool hevc, Hooks hooks)
	: width_(width), height_(height), hevc_(hevc), hooks_(std::move(hooks)) {}

VideoDecoder::~VideoDecoder()
{
	set_window(nullptr);
}

void VideoDecoder::set_window(ANativeWindow *window)
{
	const std::lock_guard lock(surface_mutex_);
	if(window && codec_ && AMediaCodec_setOutputSurface(codec_, window) == AMEDIA_OK)
	{
		ANativeWindow_release(window_);
		window_ = window;
		return;
	}
	close();
	if(!window)
		return;
	if(!open_locked(window))
	{
		ANativeWindow_release(window);
		return;
	}
	// The new codec has no reference frames.
	hooks_.need_keyframe();
}

bool VideoDecoder::open_locked(ANativeWindow *window)
{
	const char *mime = hevc_ ? "video/hevc" : "video/avc";
	// Low-latency keys first (platform key, real-time priority, Qualcomm's own); some decoders
	// refuse them, so try again without.
	for(const bool low_latency : {true, false})
	{
		AMediaCodec *codec = AMediaCodec_createDecoderByType(mime);
		if(!codec)
			break;
		AMediaFormat *format = AMediaFormat_new();
		AMediaFormat_setString(format, AMEDIAFORMAT_KEY_MIME, mime);
		AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_WIDTH, width_);
		AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_HEIGHT, height_);
		AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_MAX_INPUT_SIZE, std::max(width_ * height_, 1024 * 1024));
		if(low_latency)
		{
			AMediaFormat_setInt32(format, "low-latency", 1);
			AMediaFormat_setInt32(format, "priority", 0);
			AMediaFormat_setInt32(format, "vendor.qti-ext-dec-low-latency.enable", 1);
			AMediaFormat_setInt32(format, "vendor.qti-ext-dec-picture-order.enable", 1);
		}
		media_status_t status = AMediaCodec_configure(codec, format, window, nullptr, 0);
		AMediaFormat_delete(format);
		if(status == AMEDIA_OK)
			status = AMediaCodec_start(codec);
		if(status != AMEDIA_OK)
		{
			log_line('W', "video: %s decoder (low latency %d) failed to start: %d", mime, low_latency, status);
			AMediaCodec_delete(codec);
			continue;
		}
		log_line('I', "video: %s %dx%d decoder started, low latency %d", mime, width_, height_, low_latency);
		codec_ = codec;
		window_ = window;
		{
			const std::lock_guard lock(queue_mutex_);
			queue_.clear();
			if(!header_.empty())
				queue_.push_back(header_);
			running_ = true;
		}
		input_thread_ = std::thread([this, log = log_current()] {
			const LogScope scope{log};
			input_loop();
		});
		output_thread_ = std::thread([this, log = log_current()] {
			const LogScope scope{log};
			output_loop();
		});
		return true;
	}
	log_line('E', "video: no %s decoder", mime);
	return false;
}

void VideoDecoder::close()
{
	if(!codec_)
		return;
	{
		const std::lock_guard lock(queue_mutex_);
		running_ = false;
		queue_.clear();
	}
	queue_cond_.notify_all();
	input_thread_.join();
	output_thread_.join();
	AMediaCodec_stop(codec_);
	AMediaCodec_delete(codec_);
	ANativeWindow_release(window_);
	codec_ = nullptr;
	window_ = nullptr;
}

bool VideoDecoder::set_header(std::span<const std::byte> header)
{
	const std::lock_guard lock(queue_mutex_);
	header_.assign(header.begin(), header.end());
	if(!running_ || header_.empty())
		return true;
	const bool full = queue_.size() >= max_queued;
	if(full)
		queue_.clear();
	queue_.push_back(header_);
	queue_cond_.notify_one();
	return !full;
}

bool VideoDecoder::submit(std::span<const std::byte> frame)
{
	const std::lock_guard lock(queue_mutex_);
	if(!running_ || queue_.size() >= max_queued)
		return false;
	queue_.emplace_back(frame.begin(), frame.end());
	queue_cond_.notify_one();
	return true;
}

bool VideoDecoder::queue_input(const std::vector<std::byte> &data)
{
	while(running_)
	{
		const ssize_t index = AMediaCodec_dequeueInputBuffer(codec_, codec_wait_us);
		if(index == AMEDIACODEC_INFO_TRY_AGAIN_LATER)
			continue;
		if(index < 0)
		{
			hooks_.rejected(static_cast<int>(index));
			return false;
		}
		size_t capacity = 0;
		uint8_t *buffer = AMediaCodec_getInputBuffer(codec_, static_cast<size_t>(index), &capacity);
		const bool fits = buffer && data.size() <= capacity;
		if(fits)
			std::memcpy(buffer, data.data(), data.size());
		const auto now = std::chrono::steady_clock::now().time_since_epoch();
		const auto pts = std::chrono::duration_cast<std::chrono::microseconds>(now).count();
		const media_status_t status = AMediaCodec_queueInputBuffer(codec_, static_cast<size_t>(index), 0,
				fits ? data.size() : 0, static_cast<uint64_t>(pts), 0);
		if(fits && status == AMEDIA_OK)
			return true;
		log_line('W', "video: frame of %zu bytes not queued (room %zu, status %d)", data.size(), capacity, status);
		hooks_.rejected(status);
		return false;
	}
	return false;
}

void VideoDecoder::input_loop()
{
	while(true)
	{
		std::vector<std::byte> data;
		{
			std::unique_lock lock(queue_mutex_);
			queue_cond_.wait(lock, [this] { return !running_ || !queue_.empty(); });
			if(!running_)
				return;
			data = std::move(queue_.front());
			queue_.pop_front();
		}
		if(!queue_input(data) && running_)
			std::this_thread::sleep_for(std::chrono::milliseconds(1));
	}
}

void VideoDecoder::output_loop()
{
	int errors = 0;
	uint64_t shown = 0, skipped = 0;
	while(running_)
	{
		AMediaCodecBufferInfo info;
		ssize_t index = AMediaCodec_dequeueOutputBuffer(codec_, &info, codec_wait_us);
		if(index >= 0)
		{
			errors = 0;
			// When the screen is behind, several frames are ready: showing them all would only add delay
			AMediaCodecBufferInfo newer;
			for(ssize_t next; (next = AMediaCodec_dequeueOutputBuffer(codec_, &newer, 0)) >= 0;)
			{
				if(newer.size == 0)
				{
					AMediaCodec_releaseOutputBuffer(codec_, static_cast<size_t>(next), false);
					continue;
				}
				AMediaCodec_releaseOutputBuffer(codec_, static_cast<size_t>(index), false);
				if(info.size != 0)
					++skipped;
				index = next;
				info = newer;
			}
			const bool show = info.size != 0;
			AMediaCodec_releaseOutputBuffer(codec_, static_cast<size_t>(index), show);
			if(show)
			{
				++shown;
				++rendered_;
				hooks_.presented();
			}
		}
		else if(index != AMEDIACODEC_INFO_TRY_AGAIN_LATER && index != AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED
				&& index != AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED)
		{
			if(errors++ == 0)
			{
				log_line('E', "video: decoder output error %zd", index);
				hooks_.rejected(static_cast<int>(index));
			}
			std::this_thread::sleep_for(std::chrono::milliseconds(10));
		}
	}
	log_line('I', "video: %llu frames shown, %llu skipped for a newer one",
		static_cast<unsigned long long>(shown), static_cast<unsigned long long>(skipped));
}
