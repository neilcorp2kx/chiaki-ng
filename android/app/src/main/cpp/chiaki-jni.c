// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include <jni.h>

#include <android/log.h>

#include <chiaki/common.h>
#include <chiaki/log.h>
#include <chiaki/session.h>
#include <chiaki/discoveryservice.h>
#include <chiaki/regist.h>
#include <chiaki/remote/holepunch.h>

#include <string.h>
#include <stdlib.h>
#include <pthread.h>
#include <linux/in.h>
#include <linux/in6.h>
#include <arpa/inet.h>

#include "video-decoder.h"
#include "audio-decoder.h"
#include "audio-output.h"
#include "audio-input.h"
#include "log.h"
#include "chiaki-jni.h"

static char *strdup_jni(const char *str)
{
	if(!str)
		return NULL;
	char *r = strdup(str);
	if(!r)
		return NULL;
	for(char *c=r; *c; c++)
	{
		if(*c & (1 << 7))
			*c = '?';
	}
	return r;
}

jobject jnistr_from_ascii(JNIEnv *env, const char *str)
{
	if(!str)
		return NULL;
	char *s = strdup_jni(str);
	if(!s)
		return NULL;
	jobject r = E->NewStringUTF(env, s);
	free(s);
	return r;
}

static jbyteArray jnibytearray_create(JNIEnv *env, const uint8_t *buf, size_t buf_size)
{
	jbyteArray r = E->NewByteArray(env, buf_size);
	E->SetByteArrayRegion(env, r, 0, buf_size, (const jbyte *)buf);
	return r;
}

static jobject get_kotlin_global_object(JNIEnv *env, const char *id)
{
	size_t idlen = strlen(id);
	char *sig = malloc(idlen + 3);
	if(!sig)
		return NULL;
	sig[0] = 'L';
	memcpy(sig + 1, id, idlen);
	sig[1 + idlen] = ';';
	sig[1 + idlen + 1] = '\0';
	jclass cls = E->FindClass(env, id);
	jfieldID field_id = E->GetStaticFieldID(env, cls, "INSTANCE", sig);
	jobject r = E->GetStaticObjectField(env, cls, field_id);
	free(sig);
	return r;
}

static ChiakiLog global_log;
JavaVM *global_vm;

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved)
{
	global_vm = vm;

	android_chiaki_file_log_init(&global_log, CHIAKI_LOG_ALL & ~CHIAKI_LOG_VERBOSE, NULL);
	CHIAKI_LOGI(&global_log, "Loading Chiaki Library");
	ChiakiErrorCode err = chiaki_lib_init();
	CHIAKI_LOGI(&global_log, "Chiaki Library Init Result: %s\n", chiaki_error_string(err));
	return JNI_VERSION;
}

JNIEnv *attach_thread_jni()
{
	bool attached;
	return attach_thread_jni_ex(&attached);
}

JNIEnv *attach_thread_jni_ex(bool *attached)
{
	JNIEnv *env;
	*attached = false;
	int r = (*global_vm)->GetEnv(global_vm, (void **)&env, JNI_VERSION);
	if(r == JNI_OK)
		return env;

	if((*global_vm)->AttachCurrentThread(global_vm, &env, NULL) == 0)
	{
		*attached = true;
		return env;
	}

	CHIAKI_LOGE(&global_log, "Failed to get JNIEnv from JavaVM or attach");
	return NULL;
}

void detach_thread_jni(bool attached)
{
	// Only undo our own attach: detaching a Java thread (or a thread attached elsewhere) aborts the VM.
	if(attached)
		(*global_vm)->DetachCurrentThread(global_vm);
}

JNIEXPORT jstring JNICALL JNI_FCN(errorCodeToString)(JNIEnv *env, jobject obj, jint value)
{
	return E->NewStringUTF(env, chiaki_error_string((ChiakiErrorCode)value));
}

JNIEXPORT jstring JNICALL JNI_FCN(quitReasonToString)(JNIEnv *env, jobject obj, jint value)
{
	return E->NewStringUTF(env, chiaki_quit_reason_string((ChiakiQuitReason)value));
}

JNIEXPORT jboolean JNICALL JNI_FCN(quitReasonIsError)(JNIEnv *env, jobject obj, jint value)
{
	return chiaki_quit_reason_is_error(value);
}

JNIEXPORT jobject JNICALL JNI_FCN(videoProfilePreset)(JNIEnv *env, jobject obj, jint resolution_preset, jint fps_preset, jobject codec)
{
	ChiakiConnectVideoProfile profile = { 0 };
	chiaki_connect_video_profile_preset(&profile, (ChiakiVideoResolutionPreset)resolution_preset, (ChiakiVideoFPSPreset)fps_preset);
	jclass profile_class = E->FindClass(env, BASE_PACKAGE"/ConnectVideoProfile");
	jmethodID profile_ctor = E->GetMethodID(env, profile_class, "<init>", "(IIIIL"BASE_PACKAGE"/Codec;)V");
	return E->NewObject(env, profile_class, profile_ctor, profile.width, profile.height, profile.max_fps, profile.bitrate, codec);
}

typedef struct android_chiaki_session_t
{
	ChiakiSession session;
	ChiakiLog *log;
	jobject java_session;
	jclass java_session_class;
	jmethodID java_session_event_connected_meth;
	jmethodID java_session_event_login_pin_request_meth;
	jmethodID java_session_event_quit_meth;
	jmethodID java_session_event_rumble_meth;
	jfieldID java_controller_state_buttons;
	jfieldID java_controller_state_l2_state;
	jfieldID java_controller_state_r2_state;
	jfieldID java_controller_state_left_x;
	jfieldID java_controller_state_left_y;
	jfieldID java_controller_state_right_x;
	jfieldID java_controller_state_right_y;
	jfieldID java_controller_state_touches;
	jfieldID java_controller_state_gyro_x;
	jfieldID java_controller_state_gyro_y;
	jfieldID java_controller_state_gyro_z;
	jfieldID java_controller_state_accel_x;
	jfieldID java_controller_state_accel_y;
	jfieldID java_controller_state_accel_z;
	jfieldID java_controller_state_orient_x;
	jfieldID java_controller_state_orient_y;
	jfieldID java_controller_state_orient_z;
	jfieldID java_controller_state_orient_w;
	jfieldID java_controller_touch_x;
	jfieldID java_controller_touch_y;
	jfieldID java_controller_touch_id;

	jmethodID java_session_event_regist_meth;
	jmethodID java_session_event_keyboard_meth;
	jmethodID java_session_event_led_meth;
	jmethodID java_session_event_status_meth;
	// Connection progress for the UI, taken from key log messages (see android_chiaki_status_log_cb)
	ChiakiLogCb status_log_orig_cb;
	void *status_log_orig_user;
	jmethodID java_session_event_player_index_meth;

	// Haptics as rumble (connect_info.enable_dualsense), like the desktop GUI's PushHapticsFrame()
	int haptics_rumble_percent;
	uint32_t haptics_max_left;
	uint32_t haptics_max_right;
	int haptics_packets;
	bool haptics_rumbling;
	jclass java_target_class;
	jclass java_regist_host_class;
	jmethodID java_regist_host_ctor;

	AndroidChiakiVideoDecoder video_decoder;
	AndroidChiakiAudioDecoder audio_decoder;
	void *audio_output;

	// Microphone: capture -> Opus -> console, set up like the desktop GUI
	ChiakiOpusEncoder opus_encoder;
	void *audio_input;
	bool mic_connected;

	// Remote Play over PSN: the holepunch steps before chiaki_session_start() block for
	// several seconds, so they run on psn_thread.
	ChiakiHolepunchSession holepunch_session;
	uint8_t psn_duid[32];
	pthread_t psn_thread;
	bool psn_thread_running;
	pthread_mutex_t state_mutex;
	bool started;
	bool stop_requested;
} AndroidChiakiSession;

static jobject create_jni_target(JNIEnv *env, jclass target_class, ChiakiTarget target);

static jobject create_jni_regist_host(JNIEnv *env, jclass target_class, jclass host_class, jmethodID host_ctor, ChiakiRegisteredHost *host)
{
	return E->NewObject(env, host_class, host_ctor,
			create_jni_target(env, target_class, host->target),
			jnistr_from_ascii(env, host->ap_ssid),
			jnistr_from_ascii(env, host->ap_bssid),
			jnistr_from_ascii(env, host->ap_key),
			jnistr_from_ascii(env, host->ap_name),
			jnibytearray_create(env, host->server_mac, sizeof(host->server_mac)),
			jnistr_from_ascii(env, host->server_nickname),
			jnibytearray_create(env, (const uint8_t *)host->rp_regist_key, sizeof(host->rp_regist_key)),
			(jint)host->rp_key_type,
			jnibytearray_create(env, host->rp_key, sizeof(host->rp_key)));
}

#define REGIST_HOST_CTOR_SIG "(" \
		"L"BASE_PACKAGE"/Target;" /* target: Target */ \
		"Ljava/lang/String;" /* apSsid: String */ \
		"Ljava/lang/String;" /* apBssid: String */ \
		"Ljava/lang/String;" /* apKey: String */ \
		"Ljava/lang/String;" /* apName: String */ \
		"[B" /* serverMac: ByteArray */ \
		"Ljava/lang/String;" /* serverNickname: String */ \
		"[B" /* rpRegistKey: ByteArray */ \
		"I" /* rpKeyType: UInt */ \
		"[B" /* rpKey: ByteArray */ \
		")V"

static void android_chiaki_event_cb(ChiakiEvent *event, void *user)
{
	AndroidChiakiSession *session = user;

	bool jni_attached;
	JNIEnv *env = attach_thread_jni_ex(&jni_attached);
	if(!env)
		return;

	switch(event->type)
	{
		case CHIAKI_EVENT_CONNECTED:
			E->CallVoidMethod(env, session->java_session,
							  session->java_session_event_connected_meth);
			break;
		case CHIAKI_EVENT_LOGIN_PIN_REQUEST:
			E->CallVoidMethod(env, session->java_session,
							  session->java_session_event_login_pin_request_meth,
							  (jboolean)event->login_pin_request.pin_incorrect);
			break;
		case CHIAKI_EVENT_QUIT:
		{
			char *reason_str = strdup_jni(event->quit.reason_str);
			jstring reason_str_java = reason_str ? E->NewStringUTF(env, reason_str) : NULL;
			E->CallVoidMethod(env, session->java_session,
							  session->java_session_event_quit_meth,
							  (jint)event->quit.reason,
							  reason_str_java);
			if(reason_str_java)
				E->DeleteLocalRef(env, reason_str_java);
			free(reason_str);
			break;
		}
		case CHIAKI_EVENT_RUMBLE:
			E->CallVoidMethod(env, session->java_session,
							  session->java_session_event_rumble_meth,
							  (jint)event->rumble.left,
							  (jint)event->rumble.right);
			break;
		case CHIAKI_EVENT_REGIST:
		{
			jobject java_host = create_jni_regist_host(env, session->java_target_class,
					session->java_regist_host_class, session->java_regist_host_ctor, &event->host);
			E->CallVoidMethod(env, session->java_session, session->java_session_event_regist_meth, java_host);
			E->DeleteLocalRef(env, java_host);
			break;
		}
		case CHIAKI_EVENT_KEYBOARD_OPEN:
		case CHIAKI_EVENT_KEYBOARD_TEXT_CHANGE:
		case CHIAKI_EVENT_KEYBOARD_REMOTE_CLOSE:
		{
			jint type = event->type == CHIAKI_EVENT_KEYBOARD_OPEN ? 0 : event->type == CHIAKI_EVENT_KEYBOARD_TEXT_CHANGE ? 1 : 2;
			// As bytes: NewStringUTF() aborts on text that is not modified UTF-8, and this comes from the console.
			const char *text_str = event->type != CHIAKI_EVENT_KEYBOARD_REMOTE_CLOSE ? event->keyboard.text_str : NULL;
			jbyteArray text = text_str ? jnibytearray_create(env, (const uint8_t *)text_str, strlen(text_str)) : NULL;
			E->CallVoidMethod(env, session->java_session, session->java_session_event_keyboard_meth, type, text);
			if(text)
				E->DeleteLocalRef(env, text);
			break;
		}
		case CHIAKI_EVENT_LED_COLOR:
			E->CallVoidMethod(env, session->java_session, session->java_session_event_led_meth,
					(jint)event->led_state[0], (jint)event->led_state[1], (jint)event->led_state[2]);
			break;
		case CHIAKI_EVENT_PLAYER_INDEX:
			E->CallVoidMethod(env, session->java_session, session->java_session_event_player_index_meth, (jint)event->player_index);
			break;
		case CHIAKI_EVENT_HOLEPUNCH:
			CHIAKI_LOGI(session->log, "PSN data connection %s", event->data_holepunch.finished ? "established" : "pending");
			break;
		default:
			break;
	}

	detach_thread_jni(jni_attached);
}

#define HAPTICS_PACKETS_PER_RUMBLE 3 // as RUMBLE_HAPTICS_PACKETS_PER_RUMBLE in the desktop GUI
#define HAPTICS_RUMBLE_MIN_STRENGTH 100 // as HAPTIC_RUMBLE_MIN_STRENGTH

/** Haptics PCM (stereo 16 bit) -> left/right rumble strength, sent as a rumble event */
static void android_chiaki_haptics_frame(uint8_t *buf, size_t buf_size, void *user)
{
	AndroidChiakiSession *session = user;
	size_t count = buf_size / (2 * sizeof(int16_t));
	if(count == 0)
		return;
	uint32_t sum_left = 0, sum_right = 0;
	for(size_t i = 0; i < count; i++)
	{
		int16_t l, r;
		memcpy(&l, buf + i * 4, sizeof(l));
		memcpy(&r, buf + i * 4 + 2, sizeof(r));
		sum_left += (uint32_t)abs(l) * 2;
		sum_right += (uint32_t)abs(r) * 2;
	}
	uint32_t left = sum_left / count, right = sum_right / count;
	if(left > session->haptics_max_left)
		session->haptics_max_left = left;
	if(right > session->haptics_max_right)
		session->haptics_max_right = right;
	if(++session->haptics_packets < HAPTICS_PACKETS_PER_RUMBLE)
		return;

	left = session->haptics_max_left > HAPTICS_RUMBLE_MIN_STRENGTH ? session->haptics_max_left : 0;
	right = session->haptics_max_right > HAPTICS_RUMBLE_MIN_STRENGTH ? session->haptics_max_right : 0;
	session->haptics_max_left = session->haptics_max_right = 0;
	session->haptics_packets = 0;
	if(left == 0 && right == 0 && !session->haptics_rumbling)
		return;
	session->haptics_rumbling = left != 0 || right != 0;

	// Scale the 16 bit strength by the intensity setting to the 0-255 rumble range.
	uint32_t l8 = left * (uint32_t)session->haptics_rumble_percent / 100 / 256;
	uint32_t r8 = right * (uint32_t)session->haptics_rumble_percent / 100 / 256;
	ChiakiEvent event = { 0 };
	event.type = CHIAKI_EVENT_RUMBLE;
	event.rumble.left = l8 > 255 ? 255 : (uint8_t)l8;
	event.rumble.right = r8 > 255 ? 255 : (uint8_t)r8;
	android_chiaki_event_cb(&event, session);
}

static void android_chiaki_session_status(AndroidChiakiSession *session, const char *status)
{
	bool jni_attached;
	JNIEnv *env = attach_thread_jni_ex(&jni_attached);
	if(!env)
		return;
	jstring text = E->NewStringUTF(env, status);
	E->CallVoidMethod(env, session->java_session, session->java_session_event_status_meth, text);
	E->DeleteLocalRef(env, text);
	detach_thread_jni(jni_attached);
}

/** Log messages that mark connection steps, and what the user sees for them */
static const char *const status_log_steps[][2] = {
	{ "REGIST - Starting RUDP session", "Registering with the console…" },
	{ "Console auto registered successfully", "Registered. Connecting again to stream…" },
	{ "Starting session request", "Requesting a Remote Play session…" },
	{ "Sending session request", "Requesting a Remote Play session…" },
	{ "Ctrl connected", "The console accepted the connection…" },
	{ "Punching hole for data connection", "Opening the data connection through PSN…" },
	{ "Starting Senkusha", "Measuring the network…" },
	{ "Switching to Stream Connection", "Starting the video stream…" },
	{ "StreamConnection successfully received streaminfo", "Waiting for the first picture…" },
};

static void android_chiaki_status_log_cb(ChiakiLogLevel level, const char *msg, void *user)
{
	AndroidChiakiSession *session = user;
	session->status_log_orig_cb(level, msg, session->status_log_orig_user);
	if(!msg || !session->java_session_event_status_meth)
		return;
	for(size_t i = 0; i < sizeof(status_log_steps) / sizeof(status_log_steps[0]); i++)
	{
		if(strstr(msg, status_log_steps[i][0]))
		{
			android_chiaki_session_status(session, status_log_steps[i][1]);
			return;
		}
	}
}

JNIEXPORT void JNICALL JNI_FCN(sessionCreate)(JNIEnv *env, jobject obj, jobject result, jobject connect_info_obj, jstring log_file_str, jboolean log_verbose, jobject java_session)
{
	AndroidChiakiSession *session = NULL;
	ChiakiLog *log = malloc(sizeof(ChiakiLog));
	const char *log_file = log_file_str ? E->GetStringUTFChars(env, log_file_str, NULL) : NULL;
	android_chiaki_file_log_init(log, log_verbose ? CHIAKI_LOG_ALL : (CHIAKI_LOG_ALL & ~CHIAKI_LOG_VERBOSE), log_file);
	if(log_file)
		E->ReleaseStringUTFChars(env, log_file_str, log_file);

	ChiakiErrorCode err = CHIAKI_ERR_SUCCESS;
	char *host_str = NULL;

	jclass result_class = E->GetObjectClass(env, result);

	jclass connect_info_class = E->GetObjectClass(env, connect_info_obj);
	jboolean ps5 = E->GetBooleanField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "ps5", "Z"));
	jstring host_string = E->GetObjectField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "host", "Ljava/lang/String;"));
	jbyteArray regist_key_array = E->GetObjectField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "registKey", "[B"));
	jbyteArray morning_array = E->GetObjectField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "morning", "[B"));
	jobject connect_video_profile_obj = E->GetObjectField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "videoProfile", "L"BASE_PACKAGE"/ConnectVideoProfile;"));
	jclass connect_video_profile_class = E->GetObjectClass(env, connect_video_profile_obj);

	jstring duid_string = E->GetObjectField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "duid", "Ljava/lang/String;"));
	jstring psn_token_string = E->GetObjectField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "psnToken", "Ljava/lang/String;"));
	jbyteArray psn_account_id_array = E->GetObjectField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "psnAccountId", "[B"));
	jboolean auto_regist = E->GetBooleanField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "autoRegist", "Z"));
	jboolean enable_keyboard = E->GetBooleanField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "enableKeyboard", "Z"));
	jint haptics_rumble_percent = E->GetIntField(env, connect_info_obj, E->GetFieldID(env, connect_info_class, "hapticsRumblePercent", "I"));

	ChiakiConnectInfo connect_info = { 0 };
	connect_info.ps5 = ps5;
	ChiakiHolepunchSession holepunch_session = NULL;
	uint8_t psn_duid[32] = { 0 };

	const char *str_borrow = E->GetStringUTFChars(env, host_string, NULL);
	connect_info.host = host_str = strdup(str_borrow);
	E->ReleaseStringUTFChars(env, host_string, str_borrow);
	if(!connect_info.host)
	{
		err = CHIAKI_ERR_MEMORY;
		goto beach;
	}

	if(E->GetArrayLength(env, regist_key_array) != sizeof(connect_info.regist_key))
	{
		CHIAKI_LOGE(log, "Regist Key passed from Java has invalid length");
		err = CHIAKI_ERR_INVALID_DATA;
		goto beach;
	}
	jbyte *bytes = E->GetByteArrayElements(env, regist_key_array, NULL);
	memcpy(connect_info.regist_key, bytes, sizeof(connect_info.regist_key));
	E->ReleaseByteArrayElements(env, regist_key_array, bytes, JNI_ABORT);

	if(E->GetArrayLength(env, morning_array) != sizeof(connect_info.morning))
	{
		CHIAKI_LOGE(log, "Morning passed from Java has invalid length");
		err = CHIAKI_ERR_INVALID_DATA;
		goto beach;
	}
	bytes = E->GetByteArrayElements(env, morning_array, NULL);
	memcpy(connect_info.morning, bytes, sizeof(connect_info.morning));
	E->ReleaseByteArrayElements(env, morning_array, bytes, JNI_ABORT);

	connect_info.video_profile.width = (unsigned int)E->GetIntField(env, connect_video_profile_obj, E->GetFieldID(env, connect_video_profile_class, "width", "I"));
	connect_info.video_profile.height = (unsigned int)E->GetIntField(env, connect_video_profile_obj, E->GetFieldID(env, connect_video_profile_class, "height", "I"));
	connect_info.video_profile.max_fps = (unsigned int)E->GetIntField(env, connect_video_profile_obj, E->GetFieldID(env, connect_video_profile_class, "maxFPS", "I"));
	connect_info.video_profile.bitrate = (unsigned int)E->GetIntField(env, connect_video_profile_obj, E->GetFieldID(env, connect_video_profile_class, "bitrate", "I"));

	jobject codec_obj = E->GetObjectField(env, connect_video_profile_obj, E->GetFieldID(env, connect_video_profile_class, "codec", "L"BASE_PACKAGE"/Codec;"));
	jclass codec_class = E->GetObjectClass(env, codec_obj);
	jint target_value = E->GetIntField(env, codec_obj, E->GetFieldID(env, codec_class, "value", "I"));
	connect_info.video_profile.codec = (ChiakiCodec)target_value;

	connect_info.video_profile_auto_downgrade = true;
	connect_info.enable_keyboard = enable_keyboard;
	// The console sends haptics (instead of rumble, for games that use them) only to DualSense clients.
	connect_info.enable_dualsense = haptics_rumble_percent > 0;

	if(duid_string)
	{
		const char *duid = E->GetStringUTFChars(env, duid_string, NULL);
		bool duid_valid = strlen(duid) == 2 * sizeof(psn_duid);
		for(size_t i = 0; duid_valid && i < sizeof(psn_duid); i++)
		{
			unsigned int byte;
			if(sscanf(duid + 2 * i, "%2x", &byte) != 1)
				duid_valid = false;
			psn_duid[i] = (uint8_t)byte;
		}
		E->ReleaseStringUTFChars(env, duid_string, duid);
		if(!duid_valid || !psn_token_string || !psn_account_id_array
			|| E->GetArrayLength(env, psn_account_id_array) != sizeof(connect_info.psn_account_id))
		{
			CHIAKI_LOGE(log, "PSN connection needs a 64 character duid, a token and an 8 byte account id");
			err = CHIAKI_ERR_INVALID_DATA;
			goto beach;
		}
		E->GetByteArrayRegion(env, psn_account_id_array, 0, sizeof(connect_info.psn_account_id), (jbyte *)connect_info.psn_account_id);
		const char *token = E->GetStringUTFChars(env, psn_token_string, NULL);
		holepunch_session = chiaki_holepunch_session_init(token, log);
		E->ReleaseStringUTFChars(env, psn_token_string, token);
		if(!holepunch_session)
		{
			CHIAKI_LOGE(log, "Failed to init PSN holepunch session");
			err = CHIAKI_ERR_UNKNOWN;
			goto beach;
		}
		connect_info.holepunch_session = holepunch_session;
		connect_info.auto_regist = auto_regist;
	}

	session = CHIAKI_NEW(AndroidChiakiSession);
	if(!session)
	{
		err = CHIAKI_ERR_MEMORY;
		goto beach;
	}
	memset(session, 0, sizeof(AndroidChiakiSession));
	session->log = log;
	session->holepunch_session = holepunch_session;
	memcpy(session->psn_duid, psn_duid, sizeof(psn_duid));
	pthread_mutex_init(&session->state_mutex, NULL);
	err = android_chiaki_video_decoder_init(&session->video_decoder, log, connect_info.video_profile.width, connect_info.video_profile.height,
			connect_info.ps5 ? connect_info.video_profile.codec : CHIAKI_CODEC_H264);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		free(session);
		session = NULL;
		goto beach;
	}

	err = android_chiaki_audio_decoder_init(&session->audio_decoder, log);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		android_chiaki_video_decoder_fini(&session->video_decoder);
		free(session);
		session = NULL;
		goto beach;
	}

	session->audio_output = android_chiaki_audio_output_new(log);

	android_chiaki_audio_decoder_set_cb(&session->audio_decoder, android_chiaki_audio_output_settings, android_chiaki_audio_output_frame, session->audio_output);

	err = chiaki_session_init(&session->session, &connect_info, log);
	// chiaki_session_init() takes ownership of the holepunch session, also when it fails
	holepunch_session = NULL;
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(log, "JNI ChiakiSession failed to init");
		android_chiaki_video_decoder_fini(&session->video_decoder);
		android_chiaki_audio_decoder_fini(&session->audio_decoder);
		android_chiaki_audio_output_free(session->audio_output);
		free(session);
		session = NULL;
		goto beach;
	}

	session->java_session = E->NewGlobalRef(env, java_session);
	session->java_session_class = E->NewGlobalRef(env, E->GetObjectClass(env, session->java_session));
	session->java_session_event_connected_meth = E->GetMethodID(env, session->java_session_class, "eventConnected", "()V");
	session->java_session_event_login_pin_request_meth = E->GetMethodID(env, session->java_session_class, "eventLoginPinRequest", "(Z)V");
	session->java_session_event_quit_meth = E->GetMethodID(env, session->java_session_class, "eventQuit", "(ILjava/lang/String;)V");
	session->java_session_event_rumble_meth = E->GetMethodID(env, session->java_session_class, "eventRumble", "(II)V");
	session->java_session_event_regist_meth = E->GetMethodID(env, session->java_session_class, "eventRegist", "(L"BASE_PACKAGE"/RegistHost;)V");
	session->java_session_event_keyboard_meth = E->GetMethodID(env, session->java_session_class, "eventKeyboard", "(I[B)V");
	session->java_session_event_led_meth = E->GetMethodID(env, session->java_session_class, "eventLedColor", "(III)V");
	session->java_session_event_status_meth = E->GetMethodID(env, session->java_session_class, "eventStatus", "(Ljava/lang/String;)V");
	session->status_log_orig_cb = log->cb;
	session->status_log_orig_user = log->user;
	log->cb = android_chiaki_status_log_cb;
	log->user = session;
	session->java_session_event_player_index_meth = E->GetMethodID(env, session->java_session_class, "eventPlayerIndex", "(I)V");
	session->haptics_rumble_percent = haptics_rumble_percent;
	if(haptics_rumble_percent > 0)
	{
		ChiakiAudioSink haptics_sink = { 0 };
		haptics_sink.user = session;
		haptics_sink.frame_cb = android_chiaki_haptics_frame;
		chiaki_session_set_haptics_sink(&session->session, &haptics_sink);
	}
	session->java_target_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/Target"));
	session->java_regist_host_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/RegistHost"));
	session->java_regist_host_ctor = E->GetMethodID(env, session->java_regist_host_class, "<init>", REGIST_HOST_CTOR_SIG);

	jclass controller_state_class = E->FindClass(env, BASE_PACKAGE"/ControllerState");
	session->java_controller_state_buttons = E->GetFieldID(env, controller_state_class, "buttons", "I");
	session->java_controller_state_l2_state = E->GetFieldID(env, controller_state_class, "l2State", "B");
	session->java_controller_state_r2_state = E->GetFieldID(env, controller_state_class, "r2State", "B");
	session->java_controller_state_left_x = E->GetFieldID(env, controller_state_class, "leftX", "S");
	session->java_controller_state_left_y = E->GetFieldID(env, controller_state_class, "leftY", "S");
	session->java_controller_state_right_x = E->GetFieldID(env, controller_state_class, "rightX", "S");
	session->java_controller_state_right_y = E->GetFieldID(env, controller_state_class, "rightY", "S");
	session->java_controller_state_touches = E->GetFieldID(env, controller_state_class, "touches", "[L"BASE_PACKAGE"/ControllerTouch;");
	session->java_controller_state_gyro_x = E->GetFieldID(env, controller_state_class, "gyroX", "F");
	session->java_controller_state_gyro_y = E->GetFieldID(env, controller_state_class, "gyroY", "F");
	session->java_controller_state_gyro_z = E->GetFieldID(env, controller_state_class, "gyroZ", "F");
	session->java_controller_state_accel_x = E->GetFieldID(env, controller_state_class, "accelX", "F");
	session->java_controller_state_accel_y = E->GetFieldID(env, controller_state_class, "accelY", "F");
	session->java_controller_state_accel_z = E->GetFieldID(env, controller_state_class, "accelZ", "F");
	session->java_controller_state_orient_x = E->GetFieldID(env, controller_state_class, "orientX", "F");
	session->java_controller_state_orient_y = E->GetFieldID(env, controller_state_class, "orientY", "F");
	session->java_controller_state_orient_z = E->GetFieldID(env, controller_state_class, "orientZ", "F");
	session->java_controller_state_orient_w = E->GetFieldID(env, controller_state_class, "orientW", "F");

	jclass controller_touch_class = E->FindClass(env, BASE_PACKAGE"/ControllerTouch");
	session->java_controller_touch_x = E->GetFieldID(env, controller_touch_class, "x", "S");
	session->java_controller_touch_y = E->GetFieldID(env, controller_touch_class, "y", "S");
	session->java_controller_touch_id = E->GetFieldID(env, controller_touch_class, "id", "B");

	chiaki_opus_encoder_init(&session->opus_encoder, log);
	ChiakiAudioHeader mic_header;
	chiaki_audio_header_set(&mic_header, 2, 16, 48000, 480);
	chiaki_opus_encoder_header(&mic_header, &session->opus_encoder, &session->session);
	session->audio_input = android_chiaki_audio_input_new(log, &session->opus_encoder);

	chiaki_session_set_event_cb(&session->session, android_chiaki_event_cb, session);
	chiaki_session_set_video_sample_cb(&session->session, android_chiaki_video_decoder_video_sample, &session->video_decoder);

	ChiakiAudioSink audio_sink;
	android_chiaki_audio_decoder_get_sink(&session->audio_decoder, &audio_sink);
	chiaki_session_set_audio_sink(&session->session, &audio_sink);

beach:
	if(holepunch_session)
		chiaki_holepunch_session_fini(holepunch_session);
	if(!session && log)
	{
		android_chiaki_file_log_fini(log);
		free(log);
	}

	free(host_str);
	E->SetIntField(env, result, E->GetFieldID(env, result_class, "errorCode", "I"), (jint)err);
	E->SetLongField(env, result, E->GetFieldID(env, result_class, "ptr", "J"), (jlong)session);
}

JNIEXPORT void JNICALL JNI_FCN(sessionFree)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	if(!session)
		return;
	session->java_session_event_status_meth = NULL; // no more status events while tearing down
	CHIAKI_LOGI(session->log, "Shutting down JNI Session");
	android_chiaki_audio_input_free(session->audio_input);
	chiaki_opus_encoder_fini(&session->opus_encoder);
	chiaki_session_fini(&session->session);
	android_chiaki_video_decoder_fini(&session->video_decoder);
	android_chiaki_audio_decoder_fini(&session->audio_decoder);
	android_chiaki_audio_output_free(session->audio_output);
	E->DeleteGlobalRef(env, session->java_session);
	E->DeleteGlobalRef(env, session->java_session_class);
	E->DeleteGlobalRef(env, session->java_target_class);
	E->DeleteGlobalRef(env, session->java_regist_host_class);
	pthread_mutex_destroy(&session->state_mutex);
	CHIAKI_LOGI(session->log, "JNI Session has quit");
	// Restore the file log, android_chiaki_file_log_fini() needs its own user pointer.
	session->log->cb = session->status_log_orig_cb;
	session->log->user = session->status_log_orig_user;
	android_chiaki_file_log_fini(session->log);
	free(session->log);
	free(session);
}

static void android_chiaki_session_send_quit(AndroidChiakiSession *session, ChiakiQuitReason reason, const char *reason_str)
{
	ChiakiEvent event = { 0 };
	event.type = CHIAKI_EVENT_QUIT;
	event.quit.reason = reason;
	event.quit.reason_str = reason_str;
	android_chiaki_event_cb(&event, session);
}

/** Same steps as the desktop GUI's StreamSession::ConnectPsnConnection() */
static void *android_chiaki_psn_connect_thread(void *user)
{
	AndroidChiakiSession *session = user;
	ChiakiHolepunchSession hp = session->holepunch_session;
	ChiakiHolepunchConsoleType console_type = session->session.connect_info.ps5 ? CHIAKI_HOLEPUNCH_CONSOLE_TYPE_PS5 : CHIAKI_HOLEPUNCH_CONSOLE_TYPE_PS4;
	const char *step = "UPnP discovery";
	android_chiaki_session_status(session, "Checking the network…");
	ChiakiErrorCode err = chiaki_holepunch_upnp_discover(hp);
	if(err != CHIAKI_ERR_SUCCESS)
		CHIAKI_LOGW(session->log, "PSN UPnP discovery failed, continuing without UPnP");
	step = "creating the PSN session";
	android_chiaki_session_status(session, "Creating a PSN session…");
	err = chiaki_holepunch_session_create(hp);
	if(err == CHIAKI_ERR_SUCCESS)
	{
		step = "creating the connection offer";
		err = holepunch_session_create_offer(hp);
	}
	if(err == CHIAKI_ERR_SUCCESS)
	{
		step = "starting the session on the console";
		android_chiaki_session_status(session, "Asking the console to start Remote Play through PSN…\nThis can take up to 30 seconds if it is in rest mode.");
		err = chiaki_holepunch_session_start(hp, session->psn_duid, console_type);
	}
	if(err == CHIAKI_ERR_SUCCESS)
	{
		step = "connecting to the console";
		android_chiaki_session_status(session, "Connecting to the console through PSN…");
		err = chiaki_holepunch_session_punch_hole(hp, CHIAKI_HOLEPUNCH_PORT_TYPE_CTRL);
	}

	pthread_mutex_lock(&session->state_mutex);
	bool stop_requested = session->stop_requested;
	if(err == CHIAKI_ERR_SUCCESS && !stop_requested)
	{
		CHIAKI_LOGI(session->log, "PSN connection established, starting session");
		err = chiaki_session_start(&session->session);
		step = "starting the stream";
		if(err == CHIAKI_ERR_SUCCESS)
			session->started = true;
	}
	pthread_mutex_unlock(&session->state_mutex);

	if(stop_requested)
		android_chiaki_session_send_quit(session, CHIAKI_QUIT_REASON_STOPPED, NULL);
	else if(err != CHIAKI_ERR_SUCCESS)
	{
		char reason[256];
		snprintf(reason, sizeof(reason), "PSN connection failed while %s: %s%s", step, chiaki_error_string(err),
				err == CHIAKI_ERR_HOST_DOWN || err == CHIAKI_ERR_HOST_UNREACH || err == CHIAKI_ERR_TIMEOUT
					? ".\n\nPSN could not reach the console. Check that it is on or in rest mode, that its system "
					  "software is up to date and signed in to PSN, and that \"Stay Connected to the Internet\" and "
					  "\"Enable Turning On PS5 from Network\" are on (Settings > System > Power Saving)." : "");
		CHIAKI_LOGE(session->log, "%s", reason);
		android_chiaki_session_send_quit(session, CHIAKI_QUIT_REASON_CTRL_CONNECT_FAILED, reason);
	}
	return NULL;
}

JNIEXPORT jint JNICALL JNI_FCN(sessionStart)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	CHIAKI_LOGI(session->log, "Start JNI Session");
	if(session->holepunch_session)
	{
		if(pthread_create(&session->psn_thread, NULL, android_chiaki_psn_connect_thread, session) != 0)
			return CHIAKI_ERR_THREAD;
		session->psn_thread_running = true;
		return CHIAKI_ERR_SUCCESS;
	}
	ChiakiErrorCode err = chiaki_session_start(&session->session);
	if(err == CHIAKI_ERR_SUCCESS)
		session->started = true;
	return err;
}

JNIEXPORT jint JNICALL JNI_FCN(sessionStop)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	CHIAKI_LOGI(session->log, "Stop JNI Session");
	pthread_mutex_lock(&session->state_mutex);
	session->stop_requested = true;
	bool started = session->started;
	pthread_mutex_unlock(&session->state_mutex);
	if(started)
		return chiaki_session_stop(&session->session);
	if(session->psn_thread_running)
		chiaki_holepunch_main_thread_cancel(session->holepunch_session, false);
	return CHIAKI_ERR_SUCCESS;
}

JNIEXPORT jint JNICALL JNI_FCN(sessionJoin)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	CHIAKI_LOGI(session->log, "Join JNI Session");
	if(session->psn_thread_running)
	{
		pthread_join(session->psn_thread, NULL);
		session->psn_thread_running = false;
	}
	pthread_mutex_lock(&session->state_mutex);
	bool started = session->started;
	pthread_mutex_unlock(&session->state_mutex);
	if(started)
	{
		// The PSN thread may have started the session after a stop request.
		if(session->stop_requested)
			chiaki_session_stop(&session->session);
		return chiaki_session_join(&session->session);
	}
	return CHIAKI_ERR_SUCCESS;
}

/** [measured bitrate Mbit/s, packet loss 0-1, RTT ms, frames rendered so far] */
JNIEXPORT jdoubleArray JNICALL JNI_FCN(sessionGetStats)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	jdouble stats[4] = {
		session->session.stream_connection.measured_bitrate,
		session->session.stream_connection.congestion_control.packet_loss,
		session->session.rtt_us / 1000.0,
		(jdouble)__atomic_load_n(&session->video_decoder.frames_rendered, __ATOMIC_RELAXED)
	};
	jdoubleArray result = E->NewDoubleArray(env, 4);
	E->SetDoubleArrayRegion(env, result, 0, 4, stats);
	return result;
}

JNIEXPORT jboolean JNICALL JNI_FCN(sessionSetMicrophone)(JNIEnv *env, jobject obj, jlong ptr, jboolean enabled)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	// chiaki_session_toggle_microphone takes the state before the change: true unmutes
	if(!enabled)
	{
		chiaki_session_toggle_microphone(&session->session, false);
		android_chiaki_audio_input_stop(session->audio_input);
		return true;
	}
	if(!android_chiaki_audio_input_start(session->audio_input))
		return false;
	if(!session->mic_connected)
	{
		chiaki_session_connect_microphone(&session->session);
		session->mic_connected = true;
	}
	chiaki_session_toggle_microphone(&session->session, true);
	return true;
}

/** Lets the app add its own lines (for example the input devices) to the session log */
JNIEXPORT void JNICALL JNI_FCN(sessionLogInfo)(JNIEnv *env, jobject obj, jlong ptr, jstring message_string)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	const char *message = E->GetStringUTFChars(env, message_string, NULL);
	if(message)
	{
		CHIAKI_LOGI(session->log, "%s", message);
		E->ReleaseStringUTFChars(env, message_string, message);
	}
}

JNIEXPORT jint JNICALL JNI_FCN(sessionGotoBed)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	return chiaki_session_goto_bed(&session->session);
}

JNIEXPORT jint JNICALL JNI_FCN(sessionKeyboardSetText)(JNIEnv *env, jobject obj, jlong ptr, jstring text_string)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	const char *text = E->GetStringUTFChars(env, text_string, NULL);
	ChiakiErrorCode err = chiaki_session_keyboard_set_text(&session->session, text);
	E->ReleaseStringUTFChars(env, text_string, text);
	return err;
}

JNIEXPORT jint JNICALL JNI_FCN(sessionKeyboardAccept)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	return chiaki_session_keyboard_accept(&session->session);
}

JNIEXPORT jint JNICALL JNI_FCN(sessionKeyboardReject)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	return chiaki_session_keyboard_reject(&session->session);
}

JNIEXPORT void JNICALL JNI_FCN(setCaInfo)(JNIEnv *env, jobject obj, jstring path_string)
{
	const char *path = path_string ? E->GetStringUTFChars(env, path_string, NULL) : NULL;
	chiaki_holepunch_set_ca_info(path);
	if(path)
		E->ReleaseStringUTFChars(env, path_string, path);
}

JNIEXPORT jboolean JNICALL JNI_FCN(psnTlsSelfTest)(JNIEnv *env, jobject obj, jstring host_string)
{
	ChiakiLog log;
	android_chiaki_file_log_init(&log, CHIAKI_LOG_ALL & ~CHIAKI_LOG_VERBOSE, NULL);
	const char *host = E->GetStringUTFChars(env, host_string, NULL);
	ChiakiErrorCode err = chiaki_holepunch_tls_self_test(host, &log);
	E->ReleaseStringUTFChars(env, host_string, host);
	android_chiaki_file_log_fini(&log);
	return err == CHIAKI_ERR_SUCCESS;
}

JNIEXPORT jobjectArray JNICALL JNI_FCN(psnListDevices)(JNIEnv *env, jobject obj, jstring token_string, jstring log_file_string)
{
	// Called on a Java thread: the JNI log would detach it from the VM, so log to logcat and a file.
	ChiakiLog log;
	const char *log_file = log_file_string ? E->GetStringUTFChars(env, log_file_string, NULL) : NULL;
	android_chiaki_file_log_init(&log, CHIAKI_LOG_ALL & ~CHIAKI_LOG_VERBOSE, log_file);
	if(log_file)
		E->ReleaseStringUTFChars(env, log_file_string, log_file);
	jclass device_class = E->FindClass(env, BASE_PACKAGE"/PsnDevice");
	jmethodID device_ctor = E->GetMethodID(env, device_class, "<init>", "(Ljava/lang/String;Ljava/lang/String;ZZZ)V");

	const char *token = E->GetStringUTFChars(env, token_string, NULL);
	ChiakiHolepunchDeviceInfo *devices = NULL;
	size_t count = 0;
	ChiakiErrorCode err = chiaki_holepunch_list_devices(token, CHIAKI_HOLEPUNCH_CONSOLE_TYPE_PS5, &devices, &count, &log);
	E->ReleaseStringUTFChars(env, token_string, token);

	jobjectArray result = NULL;
	if(err == CHIAKI_ERR_SUCCESS)
	{
		result = E->NewObjectArray(env, (jsize)count, device_class, NULL);
		for(size_t i = 0; i < count; i++)
		{
			char duid_hex[2 * sizeof(devices[i].device_uid) + 1];
			for(size_t j = 0; j < sizeof(devices[i].device_uid); j++)
				snprintf(duid_hex + 2 * j, 3, "%02x", devices[i].device_uid[j]);
			char name[sizeof(devices[i].device_name) + 1];
			memcpy(name, devices[i].device_name, sizeof(devices[i].device_name));
			name[sizeof(devices[i].device_name)] = '\0';
			jobject device = E->NewObject(env, device_class, device_ctor,
					jnistr_from_ascii(env, name), E->NewStringUTF(env, duid_hex),
					(jboolean)(devices[i].type == CHIAKI_HOLEPUNCH_CONSOLE_TYPE_PS5),
					(jboolean)devices[i].remoteplay_enabled,
					(jboolean)devices[i].network_wakeup_enabled);
			E->SetObjectArrayElement(env, result, (jsize)i, device);
			E->DeleteLocalRef(env, device);
		}
		chiaki_holepunch_free_device_list(&devices);
	}
	android_chiaki_file_log_fini(&log);
	return result;
}

JNIEXPORT void JNICALL JNI_FCN(sessionSetSurface)(JNIEnv *env, jobject obj, jlong ptr, jobject surface)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	android_chiaki_video_decoder_set_surface(&session->video_decoder, env, surface);
}

JNIEXPORT void JNICALL JNI_FCN(sessionSetControllerState)(JNIEnv *env, jobject obj, jlong ptr, jobject controller_state_java)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	ChiakiControllerState controller_state;
	chiaki_controller_state_set_idle(&controller_state);
	controller_state.buttons = (uint32_t)E->GetIntField(env, controller_state_java, session->java_controller_state_buttons);
	controller_state.l2_state = (uint8_t)E->GetByteField(env, controller_state_java, session->java_controller_state_l2_state);
	controller_state.r2_state = (uint8_t)E->GetByteField(env, controller_state_java, session->java_controller_state_r2_state);
	controller_state.left_x = (int16_t)E->GetShortField(env, controller_state_java, session->java_controller_state_left_x);
	controller_state.left_y = (int16_t)E->GetShortField(env, controller_state_java, session->java_controller_state_left_y);
	controller_state.right_x = (int16_t)E->GetShortField(env, controller_state_java, session->java_controller_state_right_x);
	controller_state.right_y = (int16_t)E->GetShortField(env, controller_state_java, session->java_controller_state_right_y);
	jobjectArray touch_array = E->GetObjectField(env, controller_state_java, session->java_controller_state_touches);
	size_t touch_array_len = (size_t)E->GetArrayLength(env, touch_array);
	for(size_t i = 0; i < CHIAKI_CONTROLLER_TOUCHES_MAX; i++)
	{
		if(i < touch_array_len)
		{
			jobject touch = E->GetObjectArrayElement(env, touch_array, i);
			controller_state.touches[i].x = (uint16_t)E->GetShortField(env, touch, session->java_controller_touch_x);
			controller_state.touches[i].y = (uint16_t)E->GetShortField(env, touch, session->java_controller_touch_y);
			controller_state.touches[i].id = (int8_t)E->GetByteField(env, touch, session->java_controller_touch_id);
		}
		else
		{
			controller_state.touches[i].x = 0;
			controller_state.touches[i].y = 0;
			controller_state.touches[i].id = -1;
		}
	}
	controller_state.gyro_x = E->GetFloatField(env, controller_state_java, session->java_controller_state_gyro_x);
	controller_state.gyro_y = E->GetFloatField(env, controller_state_java, session->java_controller_state_gyro_y);
	controller_state.gyro_z = E->GetFloatField(env, controller_state_java, session->java_controller_state_gyro_z);
	controller_state.accel_x = E->GetFloatField(env, controller_state_java, session->java_controller_state_accel_x);
	controller_state.accel_y = E->GetFloatField(env, controller_state_java, session->java_controller_state_accel_y);
	controller_state.accel_z = E->GetFloatField(env, controller_state_java, session->java_controller_state_accel_z);
	controller_state.orient_x = E->GetFloatField(env, controller_state_java, session->java_controller_state_orient_x);
	controller_state.orient_y = E->GetFloatField(env, controller_state_java, session->java_controller_state_orient_y);
	controller_state.orient_z = E->GetFloatField(env, controller_state_java, session->java_controller_state_orient_z);
	controller_state.orient_w = E->GetFloatField(env, controller_state_java, session->java_controller_state_orient_w);
	chiaki_session_set_controller_state(&session->session, &controller_state);
}

JNIEXPORT void JNICALL JNI_FCN(sessionSetLoginPin)(JNIEnv *env, jobject obj, jlong ptr, jstring pin_java)
{
	AndroidChiakiSession *session = (AndroidChiakiSession *)ptr;
	const char *pin = E->GetStringUTFChars(env, pin_java, NULL);
	chiaki_session_set_login_pin(&session->session, (const uint8_t *)pin, strlen(pin));
	E->ReleaseStringUTFChars(env, pin_java, pin);
}

typedef struct android_discovery_service_t
{
	ChiakiDiscoveryService service;
	jobject java_service;
	jclass java_service_class;
	jmethodID java_service_hosts_updated_meth;

	jclass host_class;
	jmethodID host_ctor;
	jobject host_state_unknown;
	jobject host_state_ready;
	jobject host_state_standby;
} AndroidDiscoveryService;

static void android_discovery_service_cb(ChiakiDiscoveryHost *hosts, size_t hosts_count, void *user)
{
	AndroidDiscoveryService *service = user;

	CHIAKI_LOGI(&global_log, "JNI Discovery Callback got %llu hosts", (unsigned long long)hosts_count);

	bool jni_attached;
	JNIEnv *env = attach_thread_jni_ex(&jni_attached);
	if(!env)
		return;

	jobjectArray r = E->NewObjectArray(env, hosts_count, service->host_class, NULL);

	for(size_t i=0; i<hosts_count; i++)
	{
		jobject state;
		ChiakiDiscoveryHost *host = hosts + i;
		switch(host->state)
		{
			case CHIAKI_DISCOVERY_HOST_STATE_STANDBY:
				state = service->host_state_standby;
				break;
			case CHIAKI_DISCOVERY_HOST_STATE_READY:
				state = service->host_state_ready;
				break;
			default:
				state = service->host_state_unknown;
				break;
		}

		jobject o = E->NewObject(env, service->host_class, service->host_ctor,
				state,
				host->host_request_port,
				jnistr_from_ascii(env, host->host_addr),
				jnistr_from_ascii(env, host->system_version),
				jnistr_from_ascii(env, host->device_discovery_protocol_version),
				jnistr_from_ascii(env, host->host_name),
				jnistr_from_ascii(env, host->host_type),
				jnistr_from_ascii(env, host->host_id),
				jnistr_from_ascii(env, host->running_app_titleid),
				jnistr_from_ascii(env, host->running_app_name));

		E->SetObjectArrayElement(env, r, i, o);
	}

	E->CallVoidMethod(env, service->java_service, service->java_service_hosts_updated_meth, r);

	detach_thread_jni(jni_attached);
}

static ChiakiErrorCode sockaddr_from_java(JNIEnv *env, jobject /*InetSocketAddress*/ sockaddr_obj, struct sockaddr **addr, size_t *addr_size)
{
	jclass sockaddr_class = E->GetObjectClass(env, sockaddr_obj);
	uint16_t port = (uint16_t)E->CallIntMethod(env, sockaddr_obj, E->GetMethodID(env, sockaddr_class, "getPort", "()I"));
	jobject addr_obj = E->CallObjectMethod(env, sockaddr_obj, E->GetMethodID(env, sockaddr_class, "getAddress", "()Ljava/net/InetAddress;"));
	jclass addr_class = E->GetObjectClass(env, addr_obj);
	jbyteArray addr_byte_array = E->CallObjectMethod(env, addr_obj, E->GetMethodID(env, addr_class, "getAddress", "()[B"));
	jsize addr_byte_array_len = E->GetArrayLength(env, addr_byte_array);

	if(addr_byte_array_len == 4)
	{
		struct sockaddr_in *inaddr = CHIAKI_NEW(struct sockaddr_in);
		if(!inaddr)
			return CHIAKI_ERR_MEMORY;
		memset(inaddr, 0, sizeof(*inaddr));
		inaddr->sin_family = AF_INET;
		jbyte *bytes = E->GetByteArrayElements(env, addr_byte_array, NULL);
		memcpy(&inaddr->sin_addr.s_addr, bytes, sizeof(inaddr->sin_addr.s_addr));
		E->ReleaseByteArrayElements(env, addr_byte_array, bytes, JNI_ABORT);
		inaddr->sin_port = htons(port);

		*addr = (struct sockaddr *)inaddr;
		*addr_size = sizeof(*inaddr);
	}
	else if(addr_byte_array_len == 0x10)
	{
		struct sockaddr_in6 *inaddr6 = CHIAKI_NEW(struct sockaddr_in6);
		if(!inaddr6)
			return CHIAKI_ERR_MEMORY;
		memset(inaddr6, 0, sizeof(*inaddr6));
		inaddr6->sin6_family = AF_INET6;
		jbyte *bytes = E->GetByteArrayElements(env, addr_byte_array, NULL);
		memcpy(&inaddr6->sin6_addr.in6_u, bytes, sizeof(inaddr6->sin6_addr.in6_u));
		E->ReleaseByteArrayElements(env, addr_byte_array, bytes, JNI_ABORT);
		inaddr6->sin6_port = htons(port);

		*addr = (struct sockaddr *)inaddr6;
		*addr_size = sizeof(*inaddr6);
	}
	else
		return CHIAKI_ERR_INVALID_DATA;

	return CHIAKI_ERR_SUCCESS;
}

JNIEXPORT void JNICALL JNI_FCN(discoveryServiceCreate)(JNIEnv *env, jobject obj, jobject result, jobject options_obj, jobject java_service)
{
	jclass result_class = E->GetObjectClass(env, result);
	ChiakiErrorCode err = CHIAKI_ERR_SUCCESS;
	ChiakiDiscoveryServiceOptions options = { 0 };

	AndroidDiscoveryService *service = CHIAKI_NEW(AndroidDiscoveryService);
	if(!service)
	{
		err = CHIAKI_ERR_MEMORY;
		goto beach;
	}

	jclass options_class = E->GetObjectClass(env, options_obj);

	options.hosts_max = (size_t)E->GetLongField(env, options_obj, E->GetFieldID(env, options_class, "hostsMax", "J"));
	options.host_drop_pings = (uint64_t)E->GetLongField(env, options_obj, E->GetFieldID(env, options_class, "hostDropPings", "J"));
	options.ping_ms = (uint64_t)E->GetLongField(env, options_obj, E->GetFieldID(env, options_class, "pingMs", "J"));
	options.cb = android_discovery_service_cb;
	options.cb_user = service;

	struct sockaddr *send_addr_tmp = NULL;
	err = sockaddr_from_java(env, E->GetObjectField(env, options_obj, E->GetFieldID(env, options_class, "sendAddr", "Ljava/net/InetSocketAddress;")), &send_addr_tmp, &options.send_addr_size);
	options.send_addr = (struct sockaddr_storage *)send_addr_tmp;
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(&global_log, "Failed to get sockaddr from InetSocketAddress");
		goto beach;
	}

	service->java_service = E->NewGlobalRef(env, java_service);
	service->java_service_class = E->GetObjectClass(env, service->java_service);
	service->java_service_hosts_updated_meth = E->GetMethodID(env, service->java_service_class, "hostsUpdated", "([L"BASE_PACKAGE"/DiscoveryHost;)V");

	service->host_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/DiscoveryHost"));
	service->host_ctor = E->GetMethodID(env, service->host_class, "<init>", "("
		"L"BASE_PACKAGE"/DiscoveryHost$State;"
		"S" // hostRequestPort: UShort
		"Ljava/lang/String;" // hostAddr: String?,
		"Ljava/lang/String;" // systemVersion: String?,
		"Ljava/lang/String;" // deviceDiscoveryProtocolVersion: String?,
		"Ljava/lang/String;" // hostName: String?,
		"Ljava/lang/String;" // hostType: String?,
		"Ljava/lang/String;" // hostId: String?,
		"Ljava/lang/String;" // runningAppTitleid: String?,
		"Ljava/lang/String;" // runningAppName: String?
		")V");

	jclass host_state_class = E->FindClass(env, BASE_PACKAGE"/DiscoveryHost$State");
	service->host_state_unknown = E->NewGlobalRef(env, E->GetStaticObjectField(env, host_state_class, E->GetStaticFieldID(env, host_state_class, "UNKNOWN", "L"BASE_PACKAGE"/DiscoveryHost$State;")));
	service->host_state_standby = E->NewGlobalRef(env, E->GetStaticObjectField(env, host_state_class, E->GetStaticFieldID(env, host_state_class, "STANDBY", "L"BASE_PACKAGE"/DiscoveryHost$State;")));
	service->host_state_ready = E->NewGlobalRef(env, E->GetStaticObjectField(env, host_state_class, E->GetStaticFieldID(env, host_state_class, "READY", "L"BASE_PACKAGE"/DiscoveryHost$State;")));


	err = chiaki_discovery_service_init(&service->service, &options, &global_log);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(&global_log, "Failed to create discovery service (JNI)");
		E->DeleteGlobalRef(env, service->java_service);
		E->DeleteGlobalRef(env, service->host_state_unknown);
		E->DeleteGlobalRef(env, service->host_state_standby);
		E->DeleteGlobalRef(env, service->host_state_ready);
		E->DeleteGlobalRef(env, service->host_class);
		free(service);
		goto beach;
	}

beach:
	free(options.send_addr);
	E->SetIntField(env, result, E->GetFieldID(env, result_class, "errorCode", "I"), (jint)err);
	E->SetLongField(env, result, E->GetFieldID(env, result_class, "ptr", "J"), (jlong)service);
}

JNIEXPORT void JNICALL JNI_FCN(discoveryServiceFree)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidDiscoveryService *service = (AndroidDiscoveryService *)ptr;
	if(!service)
		return;
	chiaki_discovery_service_fini(&service->service);
	E->DeleteGlobalRef(env, service->java_service);
	E->DeleteGlobalRef(env, service->host_state_unknown);
	E->DeleteGlobalRef(env, service->host_state_standby);
	E->DeleteGlobalRef(env, service->host_state_ready);
	E->DeleteGlobalRef(env, service->host_class);
	free(service);
}

JNIEXPORT jint JNICALL JNI_FCN(discoveryServiceWakeup)(JNIEnv *env, jobject obj, jlong ptr, jstring host_string, jlong user_credential, jboolean ps5)
{
	AndroidDiscoveryService *service = (AndroidDiscoveryService *)ptr;
	const char *host = E->GetStringUTFChars(env, host_string, NULL);
	ChiakiErrorCode r = chiaki_discovery_wakeup(&global_log, service ? &service->service.discovery : NULL, host, (uint64_t)user_credential, ps5);
	E->ReleaseStringUTFChars(env, host_string, host);
	return r;
}


typedef struct android_chiaki_regist_t
{
	AndroidChiakiJNILog log;
	ChiakiRegist regist;

	jobject java_regist;
	jmethodID java_regist_event_meth;

	jclass java_target_class;

	jobject java_regist_event_canceled;
	jobject java_regist_event_failed;
	jclass java_regist_event_success_class;
	jmethodID java_regist_event_success_ctor;

	jclass java_regist_host_class;
	jmethodID java_regist_host_ctor;
} AndroidChiakiRegist;

static jobject create_jni_target(JNIEnv *env, jclass target_class, ChiakiTarget target)
{
	jmethodID meth = E->GetStaticMethodID(env, target_class, "fromValue", "(I)L"BASE_PACKAGE"/Target;");
	return E->CallStaticObjectMethod(env, target_class, meth, (jint)target);
}

static void android_chiaki_regist_cb(ChiakiRegistEvent *event, void *user)
{
	AndroidChiakiRegist *regist = user;

	bool jni_attached;
	JNIEnv *env = attach_thread_jni_ex(&jni_attached);
	if(!env)
		return;

	jobject java_event = NULL;
	switch(event->type)
	{
		case CHIAKI_REGIST_EVENT_TYPE_FINISHED_CANCELED:
			java_event = regist->java_regist_event_canceled;
			break;
		case CHIAKI_REGIST_EVENT_TYPE_FINISHED_FAILED:
			java_event = regist->java_regist_event_failed;
			break;
		case CHIAKI_REGIST_EVENT_TYPE_FINISHED_SUCCESS:
		{
			jobject java_host = create_jni_regist_host(env, regist->java_target_class,
					regist->java_regist_host_class, regist->java_regist_host_ctor, event->registered_host);
			java_event = E->NewObject(env, regist->java_regist_event_success_class, regist->java_regist_event_success_ctor, java_host);
			break;
		}
	}

	if(java_event)
		E->CallVoidMethod(env, regist->java_regist, regist->java_regist_event_meth, java_event);

	detach_thread_jni(jni_attached);
}

static void android_chiaki_regist_fini_partial(JNIEnv *env, AndroidChiakiRegist *regist)
{
	android_chiaki_jni_log_fini(&regist->log, env);
	E->DeleteGlobalRef(env, regist->java_regist);
	E->DeleteGlobalRef(env, regist->java_target_class);
	E->DeleteGlobalRef(env, regist->java_regist_event_canceled);
	E->DeleteGlobalRef(env, regist->java_regist_event_failed);
	E->DeleteGlobalRef(env, regist->java_regist_event_success_class);
	E->DeleteGlobalRef(env, regist->java_regist_host_class);
}

JNIEXPORT void JNICALL JNI_FCN(registStart)(JNIEnv *env, jobject obj, jobject result, jobject regist_info_obj, jobject log_obj, jobject java_regist)
{
	jclass result_class = E->GetObjectClass(env, result);
	ChiakiErrorCode err = CHIAKI_ERR_SUCCESS;
	AndroidChiakiRegist *regist = CHIAKI_NEW(AndroidChiakiRegist);
	if(!regist)
	{
		err = CHIAKI_ERR_MEMORY;
		goto beach;
	}

	android_chiaki_jni_log_init(&regist->log, env, log_obj);

	regist->java_regist = E->NewGlobalRef(env, java_regist);
	regist->java_regist_event_meth = E->GetMethodID(env, E->GetObjectClass(env, regist->java_regist), "event", "(L"BASE_PACKAGE"/RegistEvent;)V");

	regist->java_target_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/Target"));

	regist->java_regist_event_canceled = E->NewGlobalRef(env, get_kotlin_global_object(env, BASE_PACKAGE"/RegistEventCanceled"));
	regist->java_regist_event_failed = E->NewGlobalRef(env, get_kotlin_global_object(env, BASE_PACKAGE"/RegistEventFailed"));
	regist->java_regist_event_success_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/RegistEventSuccess"));
	regist->java_regist_event_success_ctor = E->GetMethodID(env, regist->java_regist_event_success_class, "<init>", "(L"BASE_PACKAGE"/RegistHost;)V");

	regist->java_regist_host_class = E->NewGlobalRef(env, E->FindClass(env, BASE_PACKAGE"/RegistHost"));
	regist->java_regist_host_ctor = E->GetMethodID(env, regist->java_regist_host_class, "<init>", REGIST_HOST_CTOR_SIG);

	jclass regist_info_class = E->GetObjectClass(env, regist_info_obj);

	jobject target_obj = E->GetObjectField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "target", "L"BASE_PACKAGE"/Target;"));
	jclass target_class = E->GetObjectClass(env, target_obj);
	jint target_value = E->GetIntField(env, target_obj, E->GetFieldID(env, target_class, "value", "I"));

	jstring host_string = E->GetObjectField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "host", "Ljava/lang/String;"));
	jboolean broadcast = E->GetBooleanField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "broadcast", "Z"));
	jstring psn_online_id_string = E->GetObjectField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "psnOnlineId", "Ljava/lang/String;"));
	jbyteArray psn_account_id_array = E->GetObjectField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "psnAccountId", "[B"));
	jint pin = E->GetIntField(env, regist_info_obj, E->GetFieldID(env, regist_info_class, "pin", "I"));

	ChiakiRegistInfo regist_info = { 0 };
	regist_info.target = (ChiakiTarget)target_value;
	regist_info.host = E->GetStringUTFChars(env, host_string, NULL);
	regist_info.broadcast = broadcast;
	if(psn_online_id_string)
		regist_info.psn_online_id = E->GetStringUTFChars(env, psn_online_id_string, NULL);
	if(psn_account_id_array && E->GetArrayLength(env, psn_account_id_array) == sizeof(regist_info.psn_account_id))
		E->GetByteArrayRegion(env, psn_account_id_array, 0, sizeof(regist_info.psn_account_id), (jbyte *)regist_info.psn_account_id);
	regist_info.pin = (uint32_t)pin;

	err = chiaki_regist_start(&regist->regist, &regist->log.log, &regist_info, android_chiaki_regist_cb, regist);

	E->ReleaseStringUTFChars(env, host_string, regist_info.host);
	if(regist_info.psn_online_id)
		E->ReleaseStringUTFChars(env, psn_online_id_string, regist_info.psn_online_id);

	if(err != CHIAKI_ERR_SUCCESS)
	{
		android_chiaki_regist_fini_partial(env, regist);
		free(regist);
		regist = NULL;
	}

beach:
	E->SetIntField(env, result, E->GetFieldID(env, result_class, "errorCode", "I"), (jint)err);
	E->SetLongField(env, result, E->GetFieldID(env, result_class, "ptr", "J"), (jlong)regist);
}

JNIEXPORT void JNICALL JNI_FCN(registStop)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiRegist *regist = (AndroidChiakiRegist *)ptr;
	chiaki_regist_stop(&regist->regist);
}

JNIEXPORT void JNICALL JNI_FCN(registFree)(JNIEnv *env, jobject obj, jlong ptr)
{
	AndroidChiakiRegist *regist = (AndroidChiakiRegist *)ptr;
	chiaki_regist_fini(&regist->regist);
	android_chiaki_regist_fini_partial(env, regist);
	free(regist);
}
