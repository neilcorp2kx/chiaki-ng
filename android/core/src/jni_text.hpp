// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <jni.h>

#include <algorithm>
#include <string>
#include <string_view>

/// Empty for null
inline std::string string_from(JNIEnv *env, jstring text)
{
	const char *chars = text ? env->GetStringUTFChars(text, nullptr) : nullptr;
	std::string result = chars ? chars : "";
	if(chars)
		env->ReleaseStringUTFChars(text, chars);
	return result;
}

/// One field of a line whose fields are separated by tabs; names come from PSN
inline std::string field(std::string text)
{
	std::ranges::replace_if(text, [](char c) { return static_cast<unsigned char>(c) < 0x20; }, ' ');
	return text;
}

/// UTF-8 as bytes: NewStringUTF() aborts on text that is not modified UTF-8
inline jbyteArray bytes_of(JNIEnv *env, std::string_view text)
{
	const auto size = static_cast<jsize>(text.size());
	jbyteArray result = env->NewByteArray(size);
	if(result)
		env->SetByteArrayRegion(result, 0, size, reinterpret_cast<const jbyte *>(text.data()));
	return result;
}
