#include "mkmedia.h"

#include <jni.h>
#include <libavutil/avutil.h>
#include <libavutil/error.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define MEDIA_FROM_HANDLE(handle) ((Media *)(intptr_t)(handle))

/* Native method without a Media handle */
#define JNI_RAW(ret, name, ...)                                                                              \
  JNIEXPORT ret JNICALL Java_app_remuxa_mkmedia_MkMediaNative_##name(JNIEnv *env, jclass cls, ##__VA_ARGS__)

/* Native method on a Media handle, extra parameters are optional */
#define JNI_METHOD(ret, name, ...) JNI_RAW(ret, name, jlong handle, ##__VA_ARGS__)

/* Decodes one code point and advances *cursor; malformed input yields U+FFFD */
static uint32_t next_codepoint(const uint8_t **cursor, const uint8_t *end) {
  const uint8_t *ptr = *cursor;
  uint8_t byte = *ptr++;
  *cursor = ptr;
  if (byte < 0x80)
    return byte;

  int extra_bytes;
  uint32_t codepoint, min_codepoint;
  if ((byte & 0xE0) == 0xC0) {
    extra_bytes = 1, codepoint = byte & 0x1F, min_codepoint = 0x80;
  } else if ((byte & 0xF0) == 0xE0) {
    extra_bytes = 2, codepoint = byte & 0x0F, min_codepoint = 0x800;
  } else if ((byte & 0xF8) == 0xF0) {
    extra_bytes = 3, codepoint = byte & 0x07, min_codepoint = 0x10000;
  } else {
    return 0xFFFD;
  }
  if (end - ptr < extra_bytes)
    return 0xFFFD;
  for (int i = 0; i < extra_bytes; i++)
    if ((ptr[i] & 0xC0) != 0x80)
      return 0xFFFD;

  for (int i = 0; i < extra_bytes; i++)
    codepoint = (codepoint << 6) | (ptr[i] & 0x3F);
  *cursor = ptr + extra_bytes;
  if (codepoint < min_codepoint || codepoint > 0x10FFFF || (codepoint >= 0xD800 && codepoint <= 0xDFFF))
    return 0xFFFD;
  return codepoint;
}

/* Writes codepoint as UTF-8 and returns the byte count */
static size_t put_utf8(char *out, uint32_t codepoint) {
  if (codepoint < 0x80) {
    out[0] = (char)codepoint;
    return 1;
  }
  if (codepoint < 0x800) {
    out[0] = (char)(0xC0 | (codepoint >> 6));
    out[1] = (char)(0x80 | (codepoint & 0x3F));
    return 2;
  }
  if (codepoint < 0x10000) {
    out[0] = (char)(0xE0 | (codepoint >> 12));
    out[1] = (char)(0x80 | ((codepoint >> 6) & 0x3F));
    out[2] = (char)(0x80 | (codepoint & 0x3F));
    return 3;
  }
  out[0] = (char)(0xF0 | (codepoint >> 18));
  out[1] = (char)(0x80 | ((codepoint >> 12) & 0x3F));
  out[2] = (char)(0x80 | ((codepoint >> 6) & 0x3F));
  out[3] = (char)(0x80 | (codepoint & 0x3F));
  return 4;
}

/* NULL in, NULL out */
static jstring utf8_to_jstring(JNIEnv *env, const char *utf8) {
  if (!utf8)
    return NULL;

  size_t len = strlen(utf8);
  jchar *utf16 = malloc((len + 1) * sizeof(jchar)); /* UTF-16 never needs more units than UTF-8 bytes */
  if (!utf16)
    return NULL;

  const uint8_t *cursor = (const uint8_t *)utf8;
  const uint8_t *end = cursor + len;
  jsize utf16_len = 0;
  while (cursor < end) {
    uint32_t codepoint = next_codepoint(&cursor, end);
    if (codepoint <= 0xFFFF) {
      utf16[utf16_len++] = (jchar)codepoint;
    } else {
      codepoint -= 0x10000;
      utf16[utf16_len++] = (jchar)(0xD800 + (codepoint >> 10));
      utf16[utf16_len++] = (jchar)(0xDC00 + (codepoint & 0x3FF));
    }
  }

  jstring result = (*env)->NewString(env, utf16, utf16_len);
  free(utf16);
  return result;
}

/* Heap string to free() by the caller; NULL for a null jstring or on failure */
static char *jstring_to_utf8(JNIEnv *env, jstring jstr) {
  if (!jstr)
    return NULL;

  jsize len = (*env)->GetStringLength(env, jstr);
  const jchar *utf16 = (*env)->GetStringChars(env, jstr, NULL);
  if (!utf16)
    return NULL;

  char *out = malloc((size_t)len * 4 + 1);
  if (out) {
    size_t pos = 0;
    for (jsize i = 0; i < len; i++) {
      uint32_t codepoint = utf16[i];
      if (codepoint >= 0xD800 && codepoint <= 0xDBFF && i + 1 < len && utf16[i + 1] >= 0xDC00 &&
          utf16[i + 1] <= 0xDFFF) {
        codepoint = 0x10000 + (((codepoint - 0xD800) << 10) | (utf16[i + 1] - 0xDC00));
        i++;
      } else if (codepoint >= 0xD800 && codepoint <= 0xDFFF) {
        codepoint = 0xFFFD;
      }
      pos += put_utf8(out + pos, codepoint);
    }
    out[pos] = '\0';
  }

  (*env)->ReleaseStringChars(env, jstr, utf16);
  return out;
}

static void throw_mkmedia_error(JNIEnv *env, int err) {
  if ((*env)->ExceptionCheck(env))
    return;

  char message[MEDIA_ERROR_MAX];
  media_strerror(err, message, sizeof(message));

  jclass exception_class = (*env)->FindClass(env, "app/remuxa/mkmedia/MkMediaException");
  if (!exception_class)
    return;

  jmethodID ctor = (*env)->GetMethodID(env, exception_class, "<init>", "(ILjava/lang/String;)V");
  if (!ctor) {
    (*env)->ThrowNew(env, exception_class, message);
    return;
  }

  jstring jmessage = utf8_to_jstring(env, message);
  jobject exception = (*env)->NewObject(env, exception_class, ctor, (jint)err, jmessage);
  if (exception)
    (*env)->Throw(env, (jthrowable)exception);
}

/* Throws MkMediaException for negative codes and passes the code through */
static int check_status(JNIEnv *env, int status) {
  if (status < 0)
    throw_mkmedia_error(env, status);
  return status;
}

/* Copies a nullable jstring to a heap UTF-8 string; throws ENOMEM on OOM */
static bool copy_jstring_or_throw(JNIEnv *env, jstring jstr, char **out) {
  if (!jstr) {
    *out = NULL;
    return true;
  }
  *out = jstring_to_utf8(env, jstr);
  if (!*out) {
    check_status(env, AVERROR(ENOMEM));
    return false;
  }
  return true;
}

/* Lifecycle */

JNI_RAW(jlong, nativeOpenFd, jint fd, jstring jdisplay_name) {
  char *display_name;
  if (!copy_jstring_or_throw(env, jdisplay_name, &display_name))
    return 0;
  Media *media = NULL;
  int status = media_open_fd(&media, fd, display_name);
  free(display_name);
  return check_status(env, status) < 0 ? 0 : (jlong)(intptr_t)media;
}

JNI_METHOD(void, nativeClose) {
  Media *media = MEDIA_FROM_HANDLE(handle);
  media_close(&media);
}

/* FFmpeg */

JNI_RAW(jstring, nativeFfmpegVersion) {
  return utf8_to_jstring(env, av_version_info());
}

/* Container */

JNI_METHOD(jstring, nativeTitle) {
  return utf8_to_jstring(env, media_title(MEDIA_FROM_HANDLE(handle)));
}

JNI_METHOD(void, nativeSetTitle, jstring jtitle) {
  char *title;
  if (!copy_jstring_or_throw(env, jtitle, &title))
    return;
  check_status(env, media_set_title(MEDIA_FROM_HANDLE(handle), title ? title : ""));
  free(title);
}

JNI_METHOD(jlong, nativeDurationMs) {
  return media_duration_ms(MEDIA_FROM_HANDLE(handle));
}

JNI_METHOD(jstring, nativeDump) {
  char *text = NULL;
  if (check_status(env, media_dump(MEDIA_FROM_HANDLE(handle), &text)) < 0)
    return NULL;

  jstring result = utf8_to_jstring(env, text);
  media_free_string(text);
  return result;
}

/* Tracks */

JNI_METHOD(jint, nativeTrackCount) {
  return media_track_count(MEDIA_FROM_HANDLE(handle));
}

JNI_METHOD(jint, nativeTrackType, jint index) {
  return media_track_type(MEDIA_FROM_HANDLE(handle), index);
}

JNI_METHOD(jstring, nativeTrackCodec, jint index) {
  return utf8_to_jstring(env, media_track_codec(MEDIA_FROM_HANDLE(handle), index));
}

JNI_METHOD(jstring, nativeTrackName, jint index) {
  return utf8_to_jstring(env, media_track_name(MEDIA_FROM_HANDLE(handle), index));
}

JNI_METHOD(jstring, nativeTrackLanguage, jint index) {
  return utf8_to_jstring(env, media_track_language(MEDIA_FROM_HANDLE(handle), index));
}

JNI_METHOD(jboolean, nativeTrackFlag, jint index, jint flag) {
  return media_track_flag(MEDIA_FROM_HANDLE(handle), index, (TrackFlag)flag);
}

JNI_METHOD(jboolean, nativeTrackExcluded, jint index) {
  return media_track_excluded(MEDIA_FROM_HANDLE(handle), index);
}

JNI_METHOD(jint, nativeTrackWidth, jint index) {
  return media_track_width(MEDIA_FROM_HANDLE(handle), index);
}

JNI_METHOD(jint, nativeTrackHeight, jint index) {
  return media_track_height(MEDIA_FROM_HANDLE(handle), index);
}

JNI_METHOD(jint, nativeTrackChannels, jint index) {
  return media_track_channels(MEDIA_FROM_HANDLE(handle), index);
}

JNI_METHOD(jint, nativeTrackSampleRate, jint index) {
  return media_track_sample_rate(MEDIA_FROM_HANDLE(handle), index);
}

JNI_METHOD(jlong, nativeTrackBitrate, jint index) {
  return media_track_bitrate(MEDIA_FROM_HANDLE(handle), index);
}

JNI_METHOD(jstring, nativeTrackExtractExtension, jint index) {
  return utf8_to_jstring(env, media_track_extract_extension(MEDIA_FROM_HANDLE(handle), index));
}

JNI_METHOD(void, nativeSetTrackName, jint index, jstring jname) {
  char *name;
  if (!copy_jstring_or_throw(env, jname, &name))
    return;
  check_status(env, media_set_track_name(MEDIA_FROM_HANDLE(handle), index, name ? name : ""));
  free(name);
}

JNI_METHOD(void, nativeSetTrackLanguage, jint index, jstring jlanguage) {
  char *language;
  if (!copy_jstring_or_throw(env, jlanguage, &language))
    return;
  check_status(env, media_set_track_language(MEDIA_FROM_HANDLE(handle), index, language ? language : ""));
  free(language);
}

JNI_METHOD(void, nativeSetTrackFlag, jint index, jint flag, jboolean is_enabled) {
  check_status(env, media_set_track_flag(MEDIA_FROM_HANDLE(handle), index, (TrackFlag)flag, is_enabled));
}

JNI_METHOD(void, nativeSetTrackExcluded, jint index, jboolean is_excluded) {
  check_status(env, media_set_track_excluded(MEDIA_FROM_HANDLE(handle), index, is_excluded));
}

JNI_METHOD(void, nativeMoveTrack, jint from_index, jint to_index) {
  check_status(env, media_move_track(MEDIA_FROM_HANDLE(handle), from_index, to_index));
}

JNI_METHOD(jint, nativeImportTracksFd, jint fd, jstring jdisplay_name) {
  char *display_name;
  if (!copy_jstring_or_throw(env, jdisplay_name, &display_name))
    return 0;
  int status = media_import_tracks_fd(MEDIA_FROM_HANDLE(handle), fd, display_name);
  free(display_name);
  return check_status(env, status);
}

/* Chapters */

JNI_METHOD(jint, nativeChapterCount) {
  return media_chapter_count(MEDIA_FROM_HANDLE(handle));
}

JNI_METHOD(jlong, nativeChapterStartMs, jint index) {
  return media_chapter_start_ms(MEDIA_FROM_HANDLE(handle), index);
}

JNI_METHOD(jlong, nativeChapterEndMs, jint index) {
  return media_chapter_end_ms(MEDIA_FROM_HANDLE(handle), index);
}

JNI_METHOD(jstring, nativeChapterTitle, jint index) {
  return utf8_to_jstring(env, media_chapter_title(MEDIA_FROM_HANDLE(handle), index));
}

JNI_METHOD(void, nativeSetChapterTitle, jint index, jstring jtitle) {
  char *title;
  if (!copy_jstring_or_throw(env, jtitle, &title))
    return;
  check_status(env, media_set_chapter_title(MEDIA_FROM_HANDLE(handle), index, title ? title : ""));
  free(title);
}

JNI_METHOD(void, nativeSetChapterTimes, jint index, jlong start_ms, jlong end_ms) {
  check_status(env, media_set_chapter_times(MEDIA_FROM_HANDLE(handle), index, start_ms, end_ms));
}

JNI_METHOD(jint, nativeAddChapter, jlong start_ms, jlong end_ms, jstring jtitle) {
  char *title;
  if (!copy_jstring_or_throw(env, jtitle, &title))
    return 0;
  int status = media_add_chapter(MEDIA_FROM_HANDLE(handle), start_ms, end_ms, title ? title : "");
  free(title);
  return check_status(env, status);
}

JNI_METHOD(void, nativeDeleteChapter, jint index) {
  check_status(env, media_delete_chapter(MEDIA_FROM_HANDLE(handle), index));
}

/* Attachments */

JNI_METHOD(jint, nativeAttachmentCount) {
  return media_attachment_count(MEDIA_FROM_HANDLE(handle));
}

JNI_METHOD(jstring, nativeAttachmentName, jint index) {
  return utf8_to_jstring(env, media_attachment_name(MEDIA_FROM_HANDLE(handle), index));
}

JNI_METHOD(jstring, nativeAttachmentMimeType, jint index) {
  return utf8_to_jstring(env, media_attachment_mime_type(MEDIA_FROM_HANDLE(handle), index));
}

JNI_METHOD(jstring, nativeAttachmentDescription, jint index) {
  return utf8_to_jstring(env, media_attachment_description(MEDIA_FROM_HANDLE(handle), index));
}

JNI_METHOD(jlong, nativeAttachmentSize, jint index) {
  return media_attachment_size(MEDIA_FROM_HANDLE(handle), index);
}

JNI_METHOD(jboolean, nativeAttachmentExcluded, jint index) {
  return media_attachment_excluded(MEDIA_FROM_HANDLE(handle), index);
}

JNI_METHOD(void, nativeSetAttachmentName, jint index, jstring jname) {
  char *name;
  if (!copy_jstring_or_throw(env, jname, &name))
    return;
  check_status(env, media_set_attachment_name(MEDIA_FROM_HANDLE(handle), index, name ? name : ""));
  free(name);
}

JNI_METHOD(void, nativeSetAttachmentMimeType, jint index, jstring jmime_type) {
  char *mime_type;
  if (!copy_jstring_or_throw(env, jmime_type, &mime_type))
    return;
  check_status(env,
               media_set_attachment_mime_type(MEDIA_FROM_HANDLE(handle), index, mime_type ? mime_type : ""));
  free(mime_type);
}

JNI_METHOD(void, nativeSetAttachmentDescription, jint index, jstring jdescription) {
  char *description;
  if (!copy_jstring_or_throw(env, jdescription, &description))
    return;
  check_status(env, media_set_attachment_description(MEDIA_FROM_HANDLE(handle), index,
                                                     description ? description : ""));
  free(description);
}

JNI_METHOD(void, nativeSetAttachmentExcluded, jint index, jboolean is_excluded) {
  check_status(env, media_set_attachment_excluded(MEDIA_FROM_HANDLE(handle), index, is_excluded));
}

JNI_METHOD(void, nativeExtractAttachmentFd, jint index, jint fd) {
  check_status(env, media_extract_attachment_fd(MEDIA_FROM_HANDLE(handle), index, fd));
}

JNI_METHOD(jint, nativeAddAttachmentFd, jint fd, jstring jname, jstring jmime_type) {
  char *name;
  if (!copy_jstring_or_throw(env, jname, &name))
    return 0;
  char *mime_type;
  if (!copy_jstring_or_throw(env, jmime_type, &mime_type)) {
    free(name);
    return 0;
  }
  int status = media_add_attachment_fd(MEDIA_FROM_HANDLE(handle), fd, name, mime_type);
  free(name);
  free(mime_type);
  return check_status(env, status);
}

/* Write */

typedef struct {
  JNIEnv *env;
  jobject listener;
  jmethodID on_progress;
} ProgressContext;

/* Calls ProgressListener.onProgress; true (or a pending exception) cancels the write */
static int on_write_progress(int64_t done_us, int64_t total_us, void *user_data) {
  ProgressContext *ctx = user_data;
  jboolean cancel = (*ctx->env)->CallBooleanMethod(ctx->env, ctx->listener, ctx->on_progress, (jlong)done_us,
                                                   (jlong)total_us);
  return (*ctx->env)->ExceptionCheck(ctx->env) || cancel != JNI_FALSE;
}

/* Looks up the listener callback; false when it is missing */
static bool init_progress_context(JNIEnv *env, jobject listener, ProgressContext *ctx) {
  ctx->env = env;
  ctx->listener = listener;
  if (!listener)
    return true;

  jclass listener_class = (*env)->GetObjectClass(env, listener);
  ctx->on_progress = (*env)->GetMethodID(env, listener_class, "onProgress", "(JJ)Z");
  (*env)->DeleteLocalRef(env, listener_class);
  return ctx->on_progress != NULL;
}

/* Maps a write result to the JNI result: false when cancelled or an exception is pending */
static jboolean finish_write(JNIEnv *env, int status) {
  if ((*env)->ExceptionCheck(env) || status == AVERROR_EXIT)
    return JNI_FALSE;
  return check_status(env, status) < 0 ? JNI_FALSE : JNI_TRUE;
}

/* Returns false when the write was cancelled or an exception is pending */
JNI_METHOD(jboolean, nativeWriteFd, jint fd, jobject listener) {
  ProgressContext ctx = {0};
  if (!init_progress_context(env, listener, &ctx))
    return JNI_FALSE;

  int status = media_write_fd(MEDIA_FROM_HANDLE(handle), (int)fd, listener ? on_write_progress : NULL, &ctx);
  return finish_write(env, status);
}

/* Returns false when the extraction was cancelled or an exception is pending */
JNI_METHOD(jboolean, nativeExtractTrackFd, jint index, jint fd, jobject listener) {
  ProgressContext ctx = {0};
  if (!init_progress_context(env, listener, &ctx))
    return JNI_FALSE;

  int status = media_extract_track_fd(MEDIA_FROM_HANDLE(handle), index, (int)fd,
                                      listener ? on_write_progress : NULL, &ctx);
  return finish_write(env, status);
}

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved) {
  media_init();
  return JNI_VERSION_1_6;
}
