#ifndef MKMEDIA_H
#define MKMEDIA_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

/*
 * Error handling:
 *   Functions returning int give 0 (or a count/index) on success and a
 *   negative AVERROR code on failure. Use media_strerror() to get the text.
 *   Getters return an empty value ("" / 0 / false) for invalid indices.
 *
 * All files are accessed through file descriptors. The library duplicates
 * every fd it receives, so the caller keeps ownership of its own copy.
 */

#define MEDIA_ERROR_MAX 128

typedef struct Media Media;

typedef enum {
  TRACK_TYPE_VIDEO,
  TRACK_TYPE_AUDIO,
  TRACK_TYPE_SUBTITLE,
  TRACK_TYPE_OTHER,
} TrackType;

typedef enum {
  TRACK_FLAG_DEFAULT,
  TRACK_FLAG_FORCED,
  TRACK_FLAG_COMMENTARY,
  TRACK_FLAG_HEARING_IMPAIRED,
  TRACK_FLAG_VISUAL_IMPAIRED,
  TRACK_FLAG_ORIGINAL,
  TRACK_FLAG_DESCRIPTIONS,
} TrackFlag;

/* Routes FFmpeg logs to logcat. Call once at library load. */
void media_init(void);

/* Error text for a code returned by this library */
void media_strerror(int err, char *buffer, size_t buffer_size);

/* Lifecycle */
int media_open_fd(Media **media_out, int fd, const char *display_name);
void media_close(Media **media_ptr);

/* Container */
const char *media_title(const Media *media);
int media_set_title(Media *media, const char *title);
int64_t media_duration_ms(const Media *media);

/* Text produced by av_dump_format for the current state (including pending
 * edits). On success *dump_out is a heap string to release with media_free_string.
 * Meant for display only: the layout may change between FFmpeg versions, use
 * the getters for structured data. */
int media_dump(const Media *media, char **dump_out);
void media_free_string(char *text);

/* Tracks (attachments excluded) */
int media_track_count(const Media *media);
TrackType media_track_type(const Media *media, int track_index);
const char *media_track_codec(const Media *media, int track_index);
const char *media_track_name(const Media *media, int track_index);
const char *media_track_language(const Media *media, int track_index);
bool media_track_flag(const Media *media, int track_index, TrackFlag flag);
bool media_track_excluded(const Media *media, int track_index);
int media_track_width(const Media *media, int track_index);
int media_track_height(const Media *media, int track_index);
int media_track_channels(const Media *media, int track_index);
int media_track_sample_rate(const Media *media, int track_index);
int64_t media_track_bitrate(const Media *media, int track_index);
const char *media_track_extract_extension(const Media *media, int track_index);

int media_set_track_name(Media *media, int track_index, const char *name);
int media_set_track_language(Media *media, int track_index, const char *language);
int media_set_track_flag(Media *media, int track_index, TrackFlag flag, bool is_enabled);
int media_set_track_excluded(Media *media, int track_index, bool is_excluded);
int media_move_track(Media *media, int from_index, int to_index);

/* Imports every audio/video/subtitle track of another file.
 * Returns the number of tracks added; they get the indices starting at the
 * previous media_track_count(). On failure the tracks added before the
 * error stay in place. */
int media_import_tracks_fd(Media *media, int fd, const char *display_name);

/* Chapters */
int media_chapter_count(const Media *media);
int64_t media_chapter_start_ms(const Media *media, int chapter_index);
int64_t media_chapter_end_ms(const Media *media, int chapter_index);
const char *media_chapter_title(const Media *media, int chapter_index);
int media_set_chapter_title(Media *media, int chapter_index, const char *title);
int media_set_chapter_times(Media *media, int chapter_index, int64_t start_ms, int64_t end_ms);
int media_add_chapter(Media *media, int64_t start_ms, int64_t end_ms, const char *title);
int media_delete_chapter(Media *media, int chapter_index);

/* Attachments */
int media_attachment_count(const Media *media);
const char *media_attachment_name(const Media *media, int attachment_index);
const char *media_attachment_mime_type(const Media *media, int attachment_index);
const char *media_attachment_description(const Media *media, int attachment_index);
int64_t media_attachment_size(const Media *media, int attachment_index);
bool media_attachment_excluded(const Media *media, int attachment_index);
int media_set_attachment_name(Media *media, int attachment_index, const char *name);
int media_set_attachment_mime_type(Media *media, int attachment_index, const char *mime_type);
int media_set_attachment_description(Media *media, int attachment_index, const char *description);
int media_set_attachment_excluded(Media *media, int attachment_index, bool is_excluded);
int media_extract_attachment_fd(const Media *media, int attachment_index, int fd);

/* Adds the content of fd as a new attachment; returns its index.
 * mime_type may be NULL (guessed from name). */
int media_add_attachment_fd(Media *media, int fd, const char *name, const char *mime_type);

/* Output: remux with all pending edits applied.
 *
 * on_progress (optional) is called periodically with the media time written
 * so far and the total duration, both in microseconds (total is 0 when the
 * duration is unknown). Returning non-zero from it cancels the write:
 * media_write_fd then returns AVERROR_EXIT.
 *
 * On any failure or cancellation the output is truncated to zero bytes.
 * fd must not refer to one of the input files (AVERROR(EINVAL)). */
typedef int (*MediaProgressCallback)(int64_t done_us, int64_t total_us, void *user_data);

int media_write_fd(Media *media, int fd, MediaProgressCallback on_progress, void *user_data);

/* Extracts a single track to fd in its native format (falling back to Matroska
 * when no standalone container exists for the track's codec).
 * Progress, cancellation, truncation on error, and fd rules match media_write_fd. */
int media_extract_track_fd(Media *media, int track_index, int fd, MediaProgressCallback on_progress,
                           void *user_data);

#endif
