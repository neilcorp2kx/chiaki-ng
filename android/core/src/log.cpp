// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include "log.hpp"

#include <android/log.h>

#include <cstdarg>
#include <cstdio>
#include <ctime>
#include <mutex>

static std::mutex mutex;
static std::FILE *file = nullptr;
static bool log_verbose = false;

void log_open(const char *path, bool verbose)
{
	const std::lock_guard lock(mutex);
	if(file)
		std::fclose(file);
	file = path ? std::fopen(path, "w") : nullptr;
	log_verbose = verbose;
}

void log_close()
{
	log_open(nullptr, false);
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
