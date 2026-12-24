#include "mkmedia_internal.h"

#include <libavutil/avstring.h>
#include <libavutil/mathematics.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

int grow_array(void **ptr, size_t count, size_t element_size) {
  if (element_size > 0 && count > SIZE_MAX / element_size)
    return AVERROR(ENOMEM);
  void *resized = realloc(*ptr, count * element_size);
  if (!resized)
    return AVERROR(ENOMEM);
  *ptr = resized;
  return 0;
}

static const char *dict_get(const AVDictionary *dict, const char *key) {
  const AVDictionaryEntry *entry = av_dict_get(dict, key, NULL, 0);
  return entry ? entry->value : "";
}

/* Empty or NULL values remove the key */
static int dict_set(AVDictionary **dict, const char *key, const char *value) {
  int status = av_dict_set(dict, key, (value && *value) ? value : NULL, 0);
  return status < 0 ? status : 0;
}

static const char *stream_meta_get(const AVStream *stream, const char *key) {
  return stream ? dict_get(stream->metadata, key) : "";
}

static int stream_meta_set(AVStream *stream, const char *key, const char *value) {
  return stream ? dict_set(&stream->metadata, key, value) : AVERROR(EINVAL);
}

static AVStream *indexed_stream(const Media *media, const int *stream_indices, int count, int index) {
  return (index >= 0 && index < count) ? media->format_ctx->streams[stream_indices[index]] : NULL;
}

AVStream *track_stream(const Media *media, int track_index) {
  return media ? indexed_stream(media, media->track_streams, media->track_count, track_index) : NULL;
}

static AVStream *attachment_stream(const Media *media, int attachment_index) {
  return media ? indexed_stream(media, media->attachment_streams, media->attachment_count, attachment_index)
               : NULL;
}

static const AVCodecParameters *track_codec_params(const Media *media, int track_index) {
  const AVStream *stream = track_stream(media, track_index);
  return stream ? stream->codecpar : NULL;
}

static bool is_stream_excluded(const Media *media, const AVStream *stream) {
  return stream && media->stream_excluded[stream->index];
}

static int set_stream_excluded(Media *media, const AVStream *stream, bool is_excluded) {
  if (!stream)
    return AVERROR(EINVAL);
  media->stream_excluded[stream->index] = is_excluded;
  return 0;
}

static int track_flag_disposition(TrackFlag flag) {
  switch (flag) {
  case TRACK_FLAG_DEFAULT:
    return AV_DISPOSITION_DEFAULT;
  case TRACK_FLAG_FORCED:
    return AV_DISPOSITION_FORCED;
  case TRACK_FLAG_COMMENTARY:
    return AV_DISPOSITION_COMMENT;
  case TRACK_FLAG_HEARING_IMPAIRED:
    return AV_DISPOSITION_HEARING_IMPAIRED;
  case TRACK_FLAG_VISUAL_IMPAIRED:
    return AV_DISPOSITION_VISUAL_IMPAIRED;
  case TRACK_FLAG_ORIGINAL:
    return AV_DISPOSITION_ORIGINAL;
  case TRACK_FLAG_DESCRIPTIONS:
    return AV_DISPOSITION_DESCRIPTIONS;
  }
  return 0;
}

/* Adds a stream to format_ctx with the codec parameters, metadata, time base and
 * disposition of src. *stream_out receives the new stream even when copying fails. */
int clone_stream(AVFormatContext *format_ctx, const AVStream *src, AVStream **stream_out) {
  AVStream *dst = avformat_new_stream(format_ctx, NULL);
  *stream_out = dst;
  if (!dst)
    return AVERROR(ENOMEM);

  int status = avcodec_parameters_copy(dst->codecpar, src->codecpar);
  if (status < 0)
    return status;
  status = av_dict_copy(&dst->metadata, src->metadata, 0);
  if (status < 0)
    return status;

  dst->time_base = src->time_base;
  dst->disposition = src->disposition;
  return 0;
}

void source_clear_queue(MediaSource *source) {
  PacketNode *node = source->queue_head;
  while (node) {
    PacketNode *next = node->next;
    av_packet_free(&node->packet);
    free(node);
    node = next;
  }
  source->queue_head = NULL;
  source->queue_tail = NULL;
  source->queue_count = 0;
  if (source->packet)
    av_packet_unref(source->packet);
  source->has_packet = false;
}

static void source_close(MediaSource *source) {
  source_clear_queue(source);
  av_packet_free(&source->packet);
  avformat_close_input(&source->format_ctx);
  fd_io_close(&source->io);
  free(source->stream_map);
  free(source->last_in_dts);
  free(source->next_in_dts_us);
  *source = (MediaSource){0};
}

/* Opens fd as an input and probes its streams */
static int source_open(MediaSource *source, int fd, const char *display_name) {
  *source = (MediaSource){0};

  int status = fd_io_open(&source->io, fd, false);
  if (status < 0)
    return status;

  source->packet = av_packet_alloc();
  source->format_ctx = avformat_alloc_context();
  if (!source->packet || !source->format_ctx) {
    status = AVERROR(ENOMEM);
    goto fail;
  }
  source->format_ctx->pb = source->io->avio;
  source->format_ctx->flags |= AVFMT_FLAG_CUSTOM_IO;

  /* On failure FFmpeg frees the context and clears source->format_ctx */
  status = avformat_open_input(&source->format_ctx, display_name ? display_name : "", NULL, NULL);
  if (status < 0)
    goto fail;
  status = avformat_find_stream_info(source->format_ctx, NULL);
  if (status < 0)
    goto fail;

  unsigned stream_count = source->format_ctx->nb_streams;
  source->stream_count = stream_count;
  source->stream_map = malloc((stream_count + 1) * sizeof(int));
  source->last_in_dts = malloc((stream_count + 1) * sizeof(int64_t));
  source->next_in_dts_us = malloc((stream_count + 1) * sizeof(int64_t));
  if (!source->stream_map || !source->last_in_dts || !source->next_in_dts_us) {
    status = AVERROR(ENOMEM);
    goto fail;
  }
  for (unsigned i = 0; i <= stream_count; i++) {
    source->stream_map[i] = -1;
    source->last_in_dts[i] = AV_NOPTS_VALUE;
    source->next_in_dts_us[i] = AV_NOPTS_VALUE;
  }
  return 0;

fail:
  source_close(source);
  return status;
}

void media_close(Media **media_ptr) {
  Media *media = *media_ptr;
  if (!media)
    return;
  for (int i = 0; i < media->source_count; i++)
    source_close(&media->sources[i]);
  free(media->sources);
  free(media->track_streams);
  free(media->attachment_streams);
  free(media->stream_excluded);
  free(media);
  *media_ptr = NULL;
}

/* Builds a Media around an opened source and takes ownership of it */
static int media_create(Media **media_out, MediaSource *source) {
  Media *media = calloc(1, sizeof(*media));
  MediaSource *sources = malloc(sizeof(*sources));
  if (!media || !sources) {
    free(media);
    free(sources);
    source_close(source);
    return AVERROR(ENOMEM);
  }
  *sources = *source;
  media->sources = sources;
  media->source_count = 1;
  media->format_ctx = sources->format_ctx;

  unsigned stream_count = media->format_ctx->nb_streams;
  media->track_streams = calloc(stream_count + 1, sizeof(int));
  media->attachment_streams = calloc(stream_count + 1, sizeof(int));
  media->stream_excluded = calloc(stream_count + 1, sizeof(bool));
  if (!media->track_streams || !media->attachment_streams || !media->stream_excluded) {
    media_close(&media);
    return AVERROR(ENOMEM);
  }

  for (unsigned i = 0; i < stream_count; i++) {
    sources->stream_map[i] = (int)i;
    if (media->format_ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_ATTACHMENT)
      media->attachment_streams[media->attachment_count++] = (int)i;
    else
      media->track_streams[media->track_count++] = (int)i;
  }

  *media_out = media;
  return 0;
}

int media_open_fd(Media **media_out, int fd, const char *display_name) {
  if (!media_out)
    return AVERROR(EINVAL);
  *media_out = NULL;

  MediaSource source;
  int status = source_open(&source, fd, display_name);
  if (status >= 0)
    status = media_create(media_out, &source);
  if (status < 0)
    log_failure("open", status);
  return status;
}

const char *media_title(const Media *media) {
  return media ? dict_get(media->format_ctx->metadata, "title") : "";
}

int media_set_title(Media *media, const char *title) {
  return media ? dict_set(&media->format_ctx->metadata, "title", title) : AVERROR(EINVAL);
}

int64_t media_duration_ms(const Media *media) {
  if (!media || media->format_ctx->duration == AV_NOPTS_VALUE || media->format_ctx->duration < 0)
    return 0;
  return media->format_ctx->duration / 1000;
}

int media_track_count(const Media *media) {
  return media ? media->track_count : 0;
}

TrackType media_track_type(const Media *media, int track_index) {
  const AVCodecParameters *codec_params = track_codec_params(media, track_index);
  if (!codec_params)
    return TRACK_TYPE_OTHER;
  switch (codec_params->codec_type) {
  case AVMEDIA_TYPE_VIDEO:
    return TRACK_TYPE_VIDEO;
  case AVMEDIA_TYPE_AUDIO:
    return TRACK_TYPE_AUDIO;
  case AVMEDIA_TYPE_SUBTITLE:
    return TRACK_TYPE_SUBTITLE;
  default:
    return TRACK_TYPE_OTHER;
  }
}

const char *media_track_codec(const Media *media, int track_index) {
  const AVCodecParameters *codec_params = track_codec_params(media, track_index);
  return codec_params ? avcodec_get_name(codec_params->codec_id) : "";
}

const char *media_track_name(const Media *media, int track_index) {
  return stream_meta_get(track_stream(media, track_index), "title");
}

const char *media_track_language(const Media *media, int track_index) {
  return stream_meta_get(track_stream(media, track_index), "language");
}

bool media_track_flag(const Media *media, int track_index, TrackFlag flag) {
  const AVStream *stream = track_stream(media, track_index);
  return stream && (stream->disposition & track_flag_disposition(flag));
}

bool media_track_excluded(const Media *media, int track_index) {
  return is_stream_excluded(media, track_stream(media, track_index));
}

int media_track_width(const Media *media, int track_index) {
  const AVCodecParameters *codec_params = track_codec_params(media, track_index);
  return codec_params ? codec_params->width : 0;
}

int media_track_height(const Media *media, int track_index) {
  const AVCodecParameters *codec_params = track_codec_params(media, track_index);
  return codec_params ? codec_params->height : 0;
}

int media_track_channels(const Media *media, int track_index) {
  const AVCodecParameters *codec_params = track_codec_params(media, track_index);
  return codec_params ? codec_params->ch_layout.nb_channels : 0;
}

int media_track_sample_rate(const Media *media, int track_index) {
  const AVCodecParameters *codec_params = track_codec_params(media, track_index);
  return codec_params ? codec_params->sample_rate : 0;
}

/* Bitrate from the codec, falling back to the Matroska "BPS" tag */
int64_t media_track_bitrate(const Media *media, int track_index) {
  const AVStream *stream = track_stream(media, track_index);
  if (!stream)
    return 0;
  if (stream->codecpar->bit_rate > 0)
    return stream->codecpar->bit_rate;

  const char *bps = dict_get(stream->metadata, "BPS");
  char *end = NULL;
  long long parsed = strtoll(bps, &end, 10);
  return (end != bps && parsed > 0) ? (int64_t)parsed : 0;
}
int media_set_track_name(Media *media, int track_index, const char *name) {
  return stream_meta_set(track_stream(media, track_index), "title", name);
}

int media_set_track_language(Media *media, int track_index, const char *language) {
  return stream_meta_set(track_stream(media, track_index), "language", language);
}

int media_set_track_flag(Media *media, int track_index, TrackFlag flag, bool is_enabled) {
  AVStream *stream = track_stream(media, track_index);
  if (!stream)
    return AVERROR(EINVAL);
  if (is_enabled)
    stream->disposition |= track_flag_disposition(flag);
  else
    stream->disposition &= ~track_flag_disposition(flag);
  return 0;
}

int media_set_track_excluded(Media *media, int track_index, bool is_excluded) {
  return set_stream_excluded(media, track_stream(media, track_index), is_excluded);
}

int media_move_track(Media *media, int from_index, int to_index) {
  if (!track_stream(media, from_index) || !track_stream(media, to_index))
    return AVERROR(EINVAL);

  int moved_stream = media->track_streams[from_index];
  if (from_index < to_index)
    memmove(&media->track_streams[from_index], &media->track_streams[from_index + 1],
            (size_t)(to_index - from_index) * sizeof(int));
  else
    memmove(&media->track_streams[to_index + 1], &media->track_streams[to_index],
            (size_t)(from_index - to_index) * sizeof(int));
  media->track_streams[to_index] = moved_stream;
  return 0;
}

/* Registers the non-attachment streams of source as new tracks and takes
 * ownership of source. Returns the number of tracks added. */
static int import_tracks_from_source(Media *media, MediaSource *source) {
  const AVFormatContext *input_ctx = source->format_ctx;

  int candidate_count = 0;
  for (unsigned i = 0; i < input_ctx->nb_streams; i++)
    if (input_ctx->streams[i]->codecpar->codec_type != AVMEDIA_TYPE_ATTACHMENT)
      candidate_count++;
  if (candidate_count == 0) {
    source_close(source);
    return AVERROR_STREAM_NOT_FOUND;
  }

  /* Reserve all storage up front so the loop below cannot half-update it */
  int status = GROW_ARRAY(media->sources, media->source_count + 1);
  if (status >= 0)
    status = GROW_ARRAY(media->track_streams, media->track_count + candidate_count);
  if (status >= 0)
    status = GROW_ARRAY(media->stream_excluded, media->format_ctx->nb_streams + candidate_count);
  if (status < 0) {
    source_close(source);
    return status;
  }

  int added_count = 0;
  for (unsigned i = 0; i < input_ctx->nb_streams; i++) {
    if (input_ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_ATTACHMENT)
      continue;

    AVStream *cloned_stream;
    status = clone_stream(media->format_ctx, input_ctx->streams[i], &cloned_stream);
    if (cloned_stream)
      media->stream_excluded[cloned_stream->index] = false;
    if (status < 0)
      break;

    source->stream_map[i] = cloned_stream->index;
    media->track_streams[media->track_count++] = cloned_stream->index;
    added_count++;
  }

  if (added_count == 0) {
    source_close(source);
    return status < 0 ? status : AVERROR_STREAM_NOT_FOUND;
  }
  media->sources[media->source_count++] = *source;
  return status < 0 ? status : added_count;
}

int media_import_tracks_fd(Media *media, int fd, const char *display_name) {
  if (!media)
    return AVERROR(EINVAL);

  MediaSource source;
  int status = source_open(&source, fd, display_name);
  if (status >= 0)
    status = import_tracks_from_source(media, &source);
  if (status < 0)
    log_failure("import tracks", status);
  return status;
}

static AVChapter *chapter_at(const Media *media, int chapter_index) {
  return (media && chapter_index >= 0 && chapter_index < (int)media->format_ctx->nb_chapters)
             ? media->format_ctx->chapters[chapter_index]
             : NULL;
}

/* Appends chapter to format_ctx; frees it when that fails */
static int append_chapter(AVFormatContext *format_ctx, AVChapter *chapter) {
  if (av_dynarray_add_nofree(&format_ctx->chapters, (int *)&format_ctx->nb_chapters, chapter) < 0) {
    av_dict_free(&chapter->metadata);
    av_free(chapter);
    return AVERROR(ENOMEM);
  }
  return 0;
}

int media_chapter_count(const Media *media) {
  return media ? (int)media->format_ctx->nb_chapters : 0;
}

int64_t media_chapter_start_ms(const Media *media, int chapter_index) {
  const AVChapter *chapter = chapter_at(media, chapter_index);
  return chapter ? av_rescale_q(chapter->start, chapter->time_base, MS_TIME_BASE) : -1;
}

int64_t media_chapter_end_ms(const Media *media, int chapter_index) {
  const AVChapter *chapter = chapter_at(media, chapter_index);
  return chapter ? av_rescale_q(chapter->end, chapter->time_base, MS_TIME_BASE) : -1;
}

const char *media_chapter_title(const Media *media, int chapter_index) {
  const AVChapter *chapter = chapter_at(media, chapter_index);
  return chapter ? dict_get(chapter->metadata, "title") : "";
}

int media_set_chapter_title(Media *media, int chapter_index, const char *title) {
  AVChapter *chapter = chapter_at(media, chapter_index);
  return chapter ? dict_set(&chapter->metadata, "title", title) : AVERROR(EINVAL);
}

int media_set_chapter_times(Media *media, int chapter_index, int64_t start_ms, int64_t end_ms) {
  AVChapter *chapter = chapter_at(media, chapter_index);
  if (!chapter || start_ms < 0 || end_ms < start_ms)
    return AVERROR(EINVAL);
  chapter->time_base = MS_TIME_BASE;
  chapter->start = start_ms;
  chapter->end = end_ms;
  return 0;
}

int media_add_chapter(Media *media, int64_t start_ms, int64_t end_ms, const char *title) {
  if (!media || start_ms < 0 || end_ms < start_ms)
    return AVERROR(EINVAL);

  AVChapter *chapter = av_mallocz(sizeof(*chapter));
  if (!chapter)
    return AVERROR(ENOMEM);

  int64_t next_id = 1;
  for (unsigned i = 0; i < media->format_ctx->nb_chapters; i++)
    if (media->format_ctx->chapters[i]->id >= next_id)
      next_id = media->format_ctx->chapters[i]->id + 1;

  chapter->id = next_id;
  chapter->time_base = MS_TIME_BASE;
  chapter->start = start_ms;
  chapter->end = end_ms;

  int status = dict_set(&chapter->metadata, "title", title);
  if (status < 0) {
    av_dict_free(&chapter->metadata);
    av_free(chapter);
    return status;
  }
  status = append_chapter(media->format_ctx, chapter);
  return status < 0 ? status : (int)media->format_ctx->nb_chapters - 1;
}

int media_delete_chapter(Media *media, int chapter_index) {
  AVChapter *chapter = chapter_at(media, chapter_index);
  if (!chapter)
    return AVERROR(EINVAL);

  av_dict_free(&chapter->metadata);
  av_free(chapter);
  AVFormatContext *format_ctx = media->format_ctx;
  memmove(&format_ctx->chapters[chapter_index], &format_ctx->chapters[chapter_index + 1],
          (format_ctx->nb_chapters - (unsigned)chapter_index - 1) * sizeof(*format_ctx->chapters));
  format_ctx->nb_chapters--;
  return 0;
}

int copy_chapters(const AVFormatContext *input_ctx, AVFormatContext *output_ctx) {
  for (unsigned i = 0; i < input_ctx->nb_chapters; i++) {
    const AVChapter *src = input_ctx->chapters[i];
    AVChapter *dst = av_mallocz(sizeof(*dst));
    if (!dst)
      return AVERROR(ENOMEM);

    dst->id = src->id;
    dst->time_base = src->time_base;
    dst->start = src->start;
    dst->end = src->end;
    if (av_dict_copy(&dst->metadata, src->metadata, 0) < 0) {
      av_dict_free(&dst->metadata);
      av_free(dst);
      return AVERROR(ENOMEM);
    }

    int status = append_chapter(output_ctx, dst);
    if (status < 0)
      return status;
  }
  return 0;
}

int media_attachment_count(const Media *media) {
  return media ? media->attachment_count : 0;
}

const char *media_attachment_name(const Media *media, int attachment_index) {
  return stream_meta_get(attachment_stream(media, attachment_index), "filename");
}

const char *media_attachment_mime_type(const Media *media, int attachment_index) {
  return stream_meta_get(attachment_stream(media, attachment_index), "mimetype");
}

const char *media_attachment_description(const Media *media, int attachment_index) {
  return stream_meta_get(attachment_stream(media, attachment_index), "title");
}

int64_t media_attachment_size(const Media *media, int attachment_index) {
  const AVStream *stream = attachment_stream(media, attachment_index);
  return stream ? stream->codecpar->extradata_size : 0;
}

bool media_attachment_excluded(const Media *media, int attachment_index) {
  return is_stream_excluded(media, attachment_stream(media, attachment_index));
}

int media_set_attachment_name(Media *media, int attachment_index, const char *name) {
  return stream_meta_set(attachment_stream(media, attachment_index), "filename", name);
}

int media_set_attachment_mime_type(Media *media, int attachment_index, const char *mime_type) {
  return stream_meta_set(attachment_stream(media, attachment_index), "mimetype", mime_type);
}

int media_set_attachment_description(Media *media, int attachment_index, const char *description) {
  return stream_meta_set(attachment_stream(media, attachment_index), "title", description);
}

int media_set_attachment_excluded(Media *media, int attachment_index, bool is_excluded) {
  return set_stream_excluded(media, attachment_stream(media, attachment_index), is_excluded);
}

int media_extract_attachment_fd(const Media *media, int attachment_index, int fd) {
  const AVStream *stream = attachment_stream(media, attachment_index);
  if (!stream || fd < 0)
    return AVERROR(EINVAL);

  const AVCodecParameters *codec_params = stream->codecpar;
  if (codec_params->extradata_size < 0 || (codec_params->extradata_size > 0 && !codec_params->extradata))
    return AVERROR_INVALIDDATA;

  (void)lseek(fd, 0, SEEK_SET);
  (void)ftruncate(fd, 0);
  return fd_write_all(fd, codec_params->extradata, (size_t)codec_params->extradata_size);
}

static const char *guess_mime_type(const char *name) {
  static const struct {
    const char *extension;
    const char *mime_type;
  } extension_table[] = {
      {".ttf", "application/x-truetype-font"},
      {".otf", "application/vnd.ms-opentype"},
      {".woff", "font/woff"},
      {".woff2", "font/woff2"},
      {".jpg", "image/jpeg"},
      {".jpeg", "image/jpeg"},
      {".png", "image/png"},
      {".webp", "image/webp"},
      {".txt", "text/plain"},
      {".xml", "text/xml"},
      {".ass", "text/x-ssa"},
      {".srt", "application/x-subrip"},
  };
  const char *extension = strrchr(name, '.');
  if (extension)
    for (size_t i = 0; i < sizeof(extension_table) / sizeof(extension_table[0]); i++)
      if (av_strcasecmp(extension, extension_table[i].extension) == 0)
        return extension_table[i].mime_type;
  return "application/octet-stream";
}

static enum AVCodecID guess_attachment_codec(const char *mime_type) {
  if (strstr(mime_type, "truetype") || strstr(mime_type, "font/ttf"))
    return AV_CODEC_ID_TTF;
  if (strstr(mime_type, "opentype") || strstr(mime_type, "font/otf"))
    return AV_CODEC_ID_OTF;
  return AV_CODEC_ID_NONE;
}

int media_add_attachment_fd(Media *media, int fd, const char *name, const char *mime_type) {
  if (!media || fd < 0)
    return AVERROR(EINVAL);
  if (!name || !*name)
    name = "attachment";

  uint8_t *data = NULL;
  size_t size = 0;
  int status = read_fd_bytes(fd, &data, &size);
  if (status < 0) {
    log_failure("read attachment", status);
    return status;
  }
  if (!mime_type || !*mime_type)
    mime_type = guess_mime_type(name);

  /* Prepare metadata and reserve storage before creating the stream so failure leaves no orphan stream */
  AVDictionary *meta = NULL;
  status = dict_set(&meta, "filename", name);
  if (status >= 0)
    status = dict_set(&meta, "mimetype", mime_type);
  if (status >= 0)
    status = GROW_ARRAY(media->attachment_streams, media->attachment_count + 1);
  if (status >= 0)
    status = GROW_ARRAY(media->stream_excluded, media->format_ctx->nb_streams + 1);
  AVStream *stream = status >= 0 ? avformat_new_stream(media->format_ctx, NULL) : NULL;
  if (!stream) {
    av_dict_free(&meta);
    av_free(data);
    return status < 0 ? status : AVERROR(ENOMEM);
  }

  stream->codecpar->codec_type = AVMEDIA_TYPE_ATTACHMENT;
  stream->codecpar->codec_id = guess_attachment_codec(mime_type);
  stream->codecpar->extradata = data;
  stream->codecpar->extradata_size = (int)size;
  stream->metadata = meta;
  media->stream_excluded[stream->index] = false;

  media->attachment_streams[media->attachment_count] = stream->index;
  return media->attachment_count++;
}
