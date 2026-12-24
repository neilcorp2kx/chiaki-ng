// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once

#include <libchiaking/platform/default.hpp>

/// Session log: the app's log file and logcat (tag ChiakiCore). Returns the number to close it with.
int log_open(const char *path, bool verbose);
void log_close(int number);
/// The log this thread writes to: that of its LogScope, or else the one opened last
int log_current();
/// Until it goes, the thread writes to this log. A session may still be closing when the next one has opened its own.
class LogScope
{
public:
	explicit LogScope(int number);
	~LogScope();
	LogScope(const LogScope &) = delete;
	LogScope &operator=(const LogScope &) = delete;

private:
	const int previous_;
};
/// The log of one call that may run beside a stream: only this thread writes to it, and it never becomes "the one opened last".
class SideLog
{
public:
	explicit SideLog(const char *path);
	~SideLog();
	SideLog(const SideLog &) = delete;
	SideLog &operator=(const SideLog &) = delete;

private:
	const int number_;
	const LogScope scope_;
};
/// level: E, W, I, V or D as in the app's logs
[[gnu::format(printf, 2, 3)]] void log_line(char level, const char *format, ...);
/// Writes what the core has logged since the last call.
void log_drain(libchiaking::platform::DefaultPlatform &platform);
