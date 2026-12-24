// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include "log.hpp"

#include <libchiaking/detail/diagnostics/log_queue.hpp>
#include <libchiaking/platform/platform.hpp>

#include <android/log.h>

#include <cstdarg>
#include <cstdio>
#include <ctime>
#include <map>
#include <mutex>

struct Log
{
	std::FILE *file;
	bool verbose;
};

static std::mutex mutex;
static std::map<int, Log> logs;
static int last_number = 0;
/// Below 0, so that log_current() finds a session's log first
static int last_side_number = 0;
static thread_local int thread_number = 0;

int log_open(const char *path, bool verbose)
{
	const std::lock_guard lock(mutex);
	logs[++last_number] = {path ? std::fopen(path, "w") : nullptr, verbose};
	return last_number;
}

void log_close(int number)
{
	const std::lock_guard lock(mutex);
	const auto log = logs.find(number);
	if(log == logs.end())
		return;
	if(log->second.file)
		std::fclose(log->second.file);
	logs.erase(log);
}

int log_current()
{
	const std::lock_guard lock(mutex);
	return thread_number ? thread_number : logs.empty() ? 0 : logs.rbegin()->first;
}

LogScope::LogScope(int number) : previous_(thread_number) { thread_number = number; }
LogScope::~LogScope() { thread_number = previous_; }

static int open_aside(const char *path)
{
	const std::lock_guard lock(mutex);
	logs[--last_side_number] = {path ? std::fopen(path, "w") : nullptr, false};
	return last_side_number;
}

SideLog::SideLog(const char *path) : number_(open_aside(path)), scope_(number_) {}
SideLog::~SideLog() { log_close(number_); }

void log_line(char level, const char *format, ...)
{
	char text[1024];
	va_list args;
	va_start(args, format);
	std::vsnprintf(text, sizeof(text), format, args);
	va_end(args);

	const int number = log_current();
	const std::lock_guard lock(mutex);
	const auto log = logs.find(number);
	std::FILE *file = log == logs.end() ? nullptr : log->second.file;
	if((level == 'V' || level == 'D') && (log == logs.end() || !log->second.verbose))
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
