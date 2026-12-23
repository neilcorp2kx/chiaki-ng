// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include "log.hpp"

#include <libchiaking/detail/diagnostics/log_queue.hpp>
#include <libchiaking/platform/platform.hpp>

#include <android/log.h>

#include <cstdarg>
#include <cstdio>
#include <ctime>
#include <mutex>

static std::mutex mutex;
static std::FILE *file = nullptr;
static bool log_verbose = false;
static int log_number = 0;

int log_open(const char *path, bool verbose)
{
	const std::lock_guard lock(mutex);
	if(file)
		std::fclose(file);
	file = path ? std::fopen(path, "w") : nullptr;
	log_verbose = verbose;
	return ++log_number;
}

void log_close(int number)
{
	const std::lock_guard lock(mutex);
	if(number != log_number || !file)
		return;
	std::fclose(file);
	file = nullptr;
	log_verbose = false;
}

void log_line(char level, const char *format, ...)
{
	char text[1024];
	va_list args;
	va_start(args, format);
	std::vsnprintf(text, sizeof(text), format, args);
	va_end(args);

	const std::lock_guard lock(mutex);
	if((level == 'V' || level == 'D') && !log_verbose)
		return;
	const int priority = level == 'E' ? ANDROID_LOG_ERROR : level == 'W' ? ANDROID_LOG_WARN
		: level == 'I' ? ANDROID_LOG_INFO : ANDROID_LOG_DEBUG;
	__android_log_write(priority, "ChiakiCore", text);
	if(!file)
		return;
	timespec now{};
	clock_gettime(CLOCK_REALTIME, &now);
	tm local{};
	localtime_r(&now.tv_sec, &local);
	char stamp[32];
	std::strftime(stamp, sizeof(stamp), "%Y-%m-%d %H:%M:%S", &local);
	std::fprintf(file, "[%s.%03ld] [%c] %s\n", stamp, now.tv_nsec / 1'000'000, level, text);
	std::fflush(file);
}

void log_drain(libchiaking::platform::DefaultPlatform &platform)
{
	using Severity = libchiaking::platform::LogSeverity;
	while(const auto record = platform.log().read())
	{
		char level = 'I';
		switch(record->severity())
		{
			case Severity::error: level = 'E'; break;
			case Severity::warning: level = 'W'; break;
			case Severity::info: level = 'I'; break;
			case Severity::verbose: level = 'V'; break;
			case Severity::debug: level = 'D'; break;
		}
		log_line(level, "%s", record->c_str());
	}
}
