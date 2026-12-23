// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once

#include <libchiaking/platform/default.hpp>

/// Session log: the app's log file and logcat (tag ChiakiCore). Returns the number to close it with.
int log_open(const char *path, bool verbose);
/// Does nothing when another log was opened since.
void log_close(int number);
/// level: E, W, I, V or D as in the app's logs
[[gnu::format(printf, 2, 3)]] void log_line(char level, const char *format, ...);
/// Writes what the core has logged since the last call.
void log_drain(libchiaking::platform::DefaultPlatform &platform);
