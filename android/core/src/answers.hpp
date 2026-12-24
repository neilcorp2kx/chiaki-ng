// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
// Answers of PSN as lines of text for the app: "ok" and the data, or a word that says why there is none.
#pragma once
#include "log.hpp"

#include <libchiaking/users.hpp>

#include <optional>
#include <string>
#include <string_view>

/// First line of an answer without data: "expired" when a new sign-in is needed, "busy" when PSN wants a break, or "failed"
inline std::string_view refusal(const char *about, const char *what, const libchiaking::users::Unanswered &why)
{
	using Reason = libchiaking::users::Unanswered::Reason;
	log_line('E', "%s: no %s (reason %d, HTTP %d)", about, what, static_cast<int>(why.reason), why.http_status);
	switch(why.reason)
	{
		case Reason::signed_out:
		case Reason::sign_in_expired:
		case Reason::store_access_lapsed: return "expired";
		case Reason::rate_limited: return "busy";
		default: return "failed";
	}
}

/// Empty when there is no number
template<typename T> std::string number(const std::optional<T> &value) { return value ? std::to_string(*value) : ""; }
