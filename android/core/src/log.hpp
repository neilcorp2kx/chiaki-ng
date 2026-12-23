// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
/// Writes to logcat and, while a session is open, to its log file. level: E, W, I, V or D.
void log_line(char level, const char *format, ...) __attribute__((format(printf, 2, 3)));
/// path may be null. Replaces the previous file.
void log_open(const char *path, bool verbose);
void log_close();
