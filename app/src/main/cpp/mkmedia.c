#include "mkmedia.h"
#include "mkmedia_log.h"

#include <errno.h>
#include <fcntl.h>
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avstring.h>
#include <libavutil/mathematics.h>
#include <limits.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

_Static_assert(sizeof(off_t) == 8, "64-bit off_t is required for large MKV files");

#define IO_BUFFER_SIZE 32768
/* Upper bound for in-memory attachment imports to prevent OOM on Android */
#define MAX_ATTACHMENT_SIZE (128LL * 1024 * 1024)
/* Minimum media time between progress reports */
#define PROGRESS_STEP_US 250000
/* Report at least every N packets, even when timestamps do not advance */
#define PROGRESS_PACKETS 512
/* Maximum B-frame reorder depth in H.264/HEVC DPB */
#define REORDER_LOOKAHEAD 16
/* Safety bound on buffered packets per source while looking ahead */
#define MAX_SOURCE_QUEUE 512

#define MS_TIME_BASE ((AVRational){1, 1000})

#define GROW_ARRAY(ptr, count) grow_array((void **)&(ptr), (size_t)(count), sizeof(*(ptr)))

/* A file descriptor exposed to FFmpeg as an AVIOContext */
typedef struct {
  int fd;
  AVIOContext *avio;
} FdIo;

typedef struct PacketNode {
  AVPacket *packet;
  struct PacketNode *next;
} PacketNode;

/* An input file that provides packets (the main file or an imported one) */
typedef struct {
  AVFormatContext *format_ctx;
  FdIo *io;
  unsigned stream_count;   /* immutable count of streams owned by this source (sizes arrays below) */
  int *stream_map;         /* source stream index -> Media stream index, -1 if unused */
  int64_t *last_in_dts;    /* last normalized DTS per source stream index */
  int64_t *next_in_dts_us; /* predicted next DTS in AV_TIME_BASE_Q per source stream index */
  AVPacket *packet;        /* next packet ready for writing */
  PacketNode *queue_head;
  PacketNode *queue_tail;
  int queue_count;
  bool has_packet;
  bool is_eof;
  bool is_read_started;
} MediaSource;

struct Media {
  AVFormatContext *format_ctx; /* main file; also holds imported streams */
  MediaSource *sources;        /* sources[0] is the main file */
  int source_count;
  int *track_streams; /* track index -> stream index */
  int track_count;
  int *attachment_streams; /* attachment index -> stream index */
  int attachment_count;
  bool *stream_excluded; /* per stream index */
};

static int grow_array(void **ptr, size_t count, size_t element_size) {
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

static AVStream *track_stream(const Media *media, int track_index) {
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

void media_strerror(int err, char *buffer, size_t buffer_size) {
  if (buffer && buffer_size > 0)
    av_strerror(err, buffer, buffer_size);
}

static void log_failure(const char *operation, int err) {
  char message[MEDIA_ERROR_MAX];
  media_strerror(err, message, sizeof(message));
  LOG_ERROR("%s failed: %s (%d)", operation, message, err);
}

/* Adds a stream to format_ctx with the codec parameters, metadata, time base and
 * disposition of src. *stream_out receives the new stream even when copying fails. */
static int clone_stream(AVFormatContext *format_ctx, const AVStream *src, AVStream **stream_out) {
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

/* Per-thread capture of FFmpeg log output (used by media_dump) */
typedef struct {
  bool is_active;
  char *buffer;
  size_t length;
  size_t capacity;
  int err;
} LogCapture;

static _Thread_local LogCapture log_capture;

static void capture_append(int level, const char *fmt, va_list args) {
  if (level > AV_LOG_INFO || log_capture.err < 0)
    return;

  va_list args_copy;
  va_copy(args_copy, args);
  int needed = vsnprintf(NULL, 0, fmt, args_copy);
  va_end(args_copy);
  if (needed < 0)
    return;

  size_t add = (size_t)needed;
  if (add >= SIZE_MAX - log_capture.length) {
    log_capture.err = AVERROR(ENOMEM);
    return;
  }
  size_t required = log_capture.length + add + 1;
  if (required > log_capture.capacity) {
    size_t new_capacity = log_capture.capacity ? log_capture.capacity : 1024;
    while (new_capacity < required) {
      if (new_capacity > SIZE_MAX / 2) {
        new_capacity = required;
        break;
      }
      new_capacity *= 2;
    }
    char *grown = realloc(log_capture.buffer, new_capacity);
    if (!grown) {
      log_capture.err = AVERROR(ENOMEM);
      return;
    }
    log_capture.buffer = grown;
    log_capture.capacity = new_capacity;
  }
  vsnprintf(log_capture.buffer + log_capture.length, add + 1, fmt, args);
  log_capture.length += add;
}

/* Captures while media_dump runs, otherwise forwards warnings and errors to logcat */
static void ffmpeg_log_callback(void *avcl, int level, const char *fmt, va_list args) {
  level &= 0xff;
  if (log_capture.is_active) {
    capture_append(level, fmt, args);
    return;
  }
  if (level > AV_LOG_WARNING)
    return;

  static _Thread_local int print_prefix = 1;
  char line[512];
  av_log_format_line(avcl, level, fmt, args, line, sizeof(line), &print_prefix);

  size_t len = strlen(line);
  if (len > 0 && line[len - 1] == '\n')
    line[len - 1] = '\0';

  if (level <= AV_LOG_ERROR)
    LOG_ERROR("ffmpeg: %s", line);
  else
    LOG_WARN("ffmpeg: %s", line);
}

void media_init(void) {
  av_log_set_callback(ffmpeg_log_callback);
}

int media_dump(const Media *media, char **dump_out) {
  if (!dump_out)
    return AVERROR(EINVAL);
  *dump_out = NULL;
  if (!media)
    return AVERROR(EINVAL);

  log_capture = (LogCapture){.is_active = true};
  av_dump_format(media->format_ctx, 0, media->format_ctx->url ? media->format_ctx->url : "", 0);

  char *text = log_capture.buffer;
  int err = log_capture.err;
  log_capture = (LogCapture){0};

  if (err < 0) {
    free(text);
    return err;
  }
  if (!text && !(text = strdup("")))
    return AVERROR(ENOMEM);

  *dump_out = text;
  return 0;
}

void media_free_string(char *text) {
  free(text);
}

static int fd_write_all(int fd, const uint8_t *buffer, size_t size) {
  while (size > 0) {
    ssize_t written = write(fd, buffer, size);
    if (written < 0) {
      if (errno == EINTR)
        continue;
      return AVERROR(errno);
    }
    buffer += written;
    size -= (size_t)written;
  }
  return 0;
}

static int fd_io_read_packet(void *opaque, uint8_t *buffer, int size) {
  FdIo *io = opaque;
  ssize_t bytes_read;
  do {
    bytes_read = read(io->fd, buffer, (size_t)size);
  } while (bytes_read < 0 && errno == EINTR);
  if (bytes_read == 0)
    return AVERROR_EOF;
  return bytes_read < 0 ? AVERROR(errno) : (int)bytes_read;
}

static int fd_io_write_packet(void *opaque, const uint8_t *buffer, int size) {
  FdIo *io = opaque;
  int status = fd_write_all(io->fd, buffer, (size_t)size);
  return status < 0 ? status : size;
}

static int64_t fd_io_seek(void *opaque, int64_t offset, int whence) {
  FdIo *io = opaque;
  if (whence == AVSEEK_SIZE) {
    struct stat st;
    if (fstat(io->fd, &st) < 0)
      return AVERROR(errno);
    return S_ISREG(st.st_mode) ? (int64_t)st.st_size : AVERROR(ENOSYS);
  }
  off_t position = lseek(io->fd, (off_t)offset, whence & ~AVSEEK_FORCE);
  return position < 0 ? AVERROR(errno) : (int64_t)position;
}

static void fd_io_close(FdIo **io_ptr) {
  FdIo *io = *io_ptr;
  if (!io)
    return;
  if (io->avio) {
    av_freep(&io->avio->buffer);
    avio_context_free(&io->avio);
  }
  if (io->fd >= 0)
    close(io->fd);
  free(io);
  *io_ptr = NULL;
}

/* Duplicates fd and rewinds it. A writable fd is also truncated. */
static int fd_io_open(FdIo **io_out, int fd, bool is_writable) {
  *io_out = NULL;
  if (fd < 0)
    return AVERROR(EINVAL);

  FdIo *io = calloc(1, sizeof(*io));
  if (!io)
    return AVERROR(ENOMEM);

  io->fd = fcntl(fd, F_DUPFD_CLOEXEC, 0);
  if (io->fd < 0) {
    int err = AVERROR(errno);
    free(io);
    return err;
  }
  struct stat st;
  bool is_seekable = fstat(io->fd, &st) == 0 && S_ISREG(st.st_mode);
  if (is_seekable) {
    (void)lseek(io->fd, 0, SEEK_SET);
    if (is_writable && ftruncate(io->fd, 0) < 0) {
      int err = AVERROR(errno);
      fd_io_close(&io);
      return err;
    }
  }

  unsigned char *buffer = av_malloc(IO_BUFFER_SIZE);
  if (buffer)
    io->avio =
        avio_alloc_context(buffer, IO_BUFFER_SIZE, is_writable, io, is_writable ? NULL : fd_io_read_packet,
                           is_writable ? fd_io_write_packet : NULL, is_seekable ? fd_io_seek : NULL);
  if (!io->avio) {
    av_free(buffer);
    fd_io_close(&io);
    return AVERROR(ENOMEM);
  }
  io->avio->seekable = is_seekable ? AVIO_SEEKABLE_NORMAL : 0;

  *io_out = io;
  return 0;
}

/* Reads a whole regular file into a padded buffer */
static int read_fd_bytes(int fd, uint8_t **data_out, size_t *size_out) {
  struct stat st;
  if (fstat(fd, &st) < 0)
    return AVERROR(errno);
  if (!S_ISREG(st.st_mode))
    return AVERROR(S_ISDIR(st.st_mode) ? EISDIR : EINVAL);
  if (st.st_size <= 0)
    return AVERROR_INVALIDDATA;
  if ((uint64_t)st.st_size > (uint64_t)MAX_ATTACHMENT_SIZE ||
      (uint64_t)st.st_size > (uint64_t)(INT_MAX - AV_INPUT_BUFFER_PADDING_SIZE))
    return AVERROR(EFBIG);
  if (lseek(fd, 0, SEEK_SET) < 0)
    return AVERROR(errno);

  size_t file_size = (size_t)st.st_size;
  uint8_t *data = av_mallocz(file_size + AV_INPUT_BUFFER_PADDING_SIZE);
  if (!data)
    return AVERROR(ENOMEM);

  size_t total_read = 0;
  while (total_read < file_size) {
    ssize_t bytes_read = read(fd, data + total_read, file_size - total_read);
    if (bytes_read < 0 && errno == EINTR)
      continue;
    if (bytes_read < 0) {
      int err = AVERROR(errno);
      av_free(data);
      return err;
    }
    if (bytes_read == 0)
      break;
    total_read += (size_t)bytes_read;
  }
  if (total_read == 0) {
    av_free(data);
    return AVERROR_INVALIDDATA;
  }

  *data_out = data;
  *size_out = total_read;
  return 0;
}

static void source_clear_queue(MediaSource *source) {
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

typedef struct {
  enum AVCodecID codec_id;
  const char *muxer_name;
  const char *extension;
} TrackExtractFormat;

static const TrackExtractFormat TRACK_EXTRACT_FORMATS[] = {
    /* Video */
    {AV_CODEC_ID_H264, "h264", "h264"},
    {AV_CODEC_ID_HEVC, "hevc", "hevc"},
    {AV_CODEC_ID_VVC, "vvc", "vvc"},
    {AV_CODEC_ID_VP8, "ivf", "ivf"},
    {AV_CODEC_ID_VP9, "ivf", "ivf"},
    {AV_CODEC_ID_AV1, "ivf", "ivf"},
    {AV_CODEC_ID_MPEG1VIDEO, "mpeg1video", "m1v"},
    {AV_CODEC_ID_MPEG2VIDEO, "mpeg2video", "m2v"},
    {AV_CODEC_ID_MPEG4, "m4v", "m4v"},
    {AV_CODEC_ID_VC1, "vc1", "vc1"},
    {AV_CODEC_ID_MJPEG, "mjpeg", "mjpeg"},
    {AV_CODEC_ID_THEORA, "ogg", "ogv"},
    /* Audio */
    {AV_CODEC_ID_AAC, "adts", "aac"},
    {AV_CODEC_ID_AC3, "ac3", "ac3"},
    {AV_CODEC_ID_EAC3, "eac3", "eac3"},
    {AV_CODEC_ID_DTS, "dts", "dts"},
    {AV_CODEC_ID_FLAC, "flac", "flac"},
    {AV_CODEC_ID_MP3, "mp3", "mp3"},
    {AV_CODEC_ID_MP2, "mp2", "mp2"},
    {AV_CODEC_ID_OPUS, "opus", "opus"},
    {AV_CODEC_ID_VORBIS, "ogg", "ogg"},
    {AV_CODEC_ID_TRUEHD, "truehd", "thd"},
    {AV_CODEC_ID_MLP, "mlp", "mlp"},
    {AV_CODEC_ID_TTA, "tta", "tta"},
    {AV_CODEC_ID_WAVPACK, "wv", "wv"},
    {AV_CODEC_ID_PCM_U8, "wav", "wav"},
    {AV_CODEC_ID_PCM_S16LE, "wav", "wav"},
    {AV_CODEC_ID_PCM_S24LE, "wav", "wav"},
    {AV_CODEC_ID_PCM_S32LE, "wav", "wav"},
    {AV_CODEC_ID_PCM_S64LE, "wav", "wav"},
    {AV_CODEC_ID_PCM_F32LE, "wav", "wav"},
    {AV_CODEC_ID_PCM_F64LE, "wav", "wav"},
    {AV_CODEC_ID_PCM_ALAW, "wav", "wav"},
    {AV_CODEC_ID_PCM_MULAW, "wav", "wav"},
    /* Subtitle */
    {AV_CODEC_ID_SUBRIP, "srt", "srt"},
    {AV_CODEC_ID_TEXT, "srt", "srt"},
    {AV_CODEC_ID_ASS, "ass", "ass"},
    {AV_CODEC_ID_SSA, "ass", "ass"},
    {AV_CODEC_ID_WEBVTT, "webvtt", "vtt"},
    {AV_CODEC_ID_HDMV_PGS_SUBTITLE, "sup", "sup"},
};

static void resolve_track_extract_format(const AVStream *stream, const char **muxer_name_out,
                                         const char **extension_out) {
  const AVCodecParameters *codec_params = stream->codecpar;
  if (!(codec_params->codec_id == AV_CODEC_ID_AAC && codec_params->ch_layout.nb_channels > 7)) {
    size_t count = sizeof(TRACK_EXTRACT_FORMATS) / sizeof(TRACK_EXTRACT_FORMATS[0]);
    for (size_t i = 0; i < count; i++) {
      if (TRACK_EXTRACT_FORMATS[i].codec_id == codec_params->codec_id) {
        *muxer_name_out = TRACK_EXTRACT_FORMATS[i].muxer_name;
        *extension_out = TRACK_EXTRACT_FORMATS[i].extension;
        return;
      }
    }
  }

  *muxer_name_out = "matroska";
  switch (codec_params->codec_type) {
  case AVMEDIA_TYPE_AUDIO:
    *extension_out = "mka";
    break;
  case AVMEDIA_TYPE_SUBTITLE:
    *extension_out = "mks";
    break;
  default:
    *extension_out = "mkv";
    break;
  }
}

const char *media_track_extract_extension(const Media *media, int track_index) {
  const AVStream *stream = track_stream(media, track_index);
  if (!stream)
    return "";
  const char *muxer_name = NULL;
  const char *extension = NULL;
  resolve_track_extract_format(stream, &muxer_name, &extension);
  return extension;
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

static int copy_chapters(const AVFormatContext *input_ctx, AVFormatContext *output_ctx) {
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

typedef struct {
  Media *media;
  AVFormatContext *output_ctx;
  FdIo *io;
  int *output_stream_map;         /* Media stream index -> output stream index, -1 when excluded */
  int64_t *last_mux_dts;          /* last DTS passed to muxer per output stream */
  int64_t *ts_rescale_delta_last; /* state for av_rescale_delta() per output stream */
  bool is_header_written;
} MediaWriter;

static bool is_output_same_as_input(const Media *media, int out_fd) {
  struct stat out_stat;
  if (fstat(out_fd, &out_stat) < 0 || !S_ISREG(out_stat.st_mode))
    return false;

  for (int i = 0; i < media->source_count; i++) {
    struct stat in_stat;
    if (fstat(media->sources[i].io->fd, &in_stat) == 0 && in_stat.st_dev == out_stat.st_dev &&
        in_stat.st_ino == out_stat.st_ino)
      return true;
  }
  return false;
}

/* Rewinds every source that was read and clears its buffered packets */
static int reset_sources(Media *media) {
  for (int i = 0; i < media->source_count; i++) {
    MediaSource *source = &media->sources[i];
    source_clear_queue(source);
    source->is_eof = false;
    for (unsigned s = 0; s < source->stream_count; s++) {
      source->last_in_dts[s] = AV_NOPTS_VALUE;
      source->next_in_dts_us[s] = AV_NOPTS_VALUE;
    }
    if (!source->is_read_started)
      continue;

    int status = avformat_seek_file(source->format_ctx, -1, INT64_MIN, 0, INT64_MAX, 0);
    if (status < 0)
      status = av_seek_frame(source->format_ctx, -1, 0, AVSEEK_FLAG_BACKWARD);
    if (status < 0)
      return status;
  }
  return 0;
}

/* Clones the Media stream stream_index into the output (following fftools streamcopy_init) */
static int add_output_stream(MediaWriter *writer, int stream_index) {
  const AVStream *src = writer->media->format_ctx->streams[stream_index];
  AVStream *dst;
  int status = clone_stream(writer->output_ctx, src, &dst);
  if (status < 0)
    return status;

  AVCodecParameters *par = dst->codecpar;
  const struct AVCodecTag *const *codec_tags = writer->output_ctx->oformat->codec_tag;
  unsigned int supported_tag = 0;
  if (codec_tags && av_codec_get_id(codec_tags, par->codec_tag) != par->codec_id &&
      av_codec_get_tag2(codec_tags, par->codec_id, &supported_tag))
    par->codec_tag = 0;

  if (par->codec_type == AVMEDIA_TYPE_AUDIO) {
    if ((par->block_align == 1 || par->block_align == 1152 || par->block_align == 576) &&
        par->codec_id == AV_CODEC_ID_MP3)
      par->block_align = 0;
    if (par->codec_id == AV_CODEC_ID_AC3)
      par->block_align = 0;
  } else if (par->codec_type == AVMEDIA_TYPE_VIDEO) {
    AVRational sar = src->sample_aspect_ratio.num ? src->sample_aspect_ratio : par->sample_aspect_ratio;
    dst->sample_aspect_ratio = par->sample_aspect_ratio = sar;
  }

  dst->avg_frame_rate = src->avg_frame_rate;
  dst->r_frame_rate = src->r_frame_rate;
  dst->time_base = av_add_q(src->time_base, (AVRational){0, 1});

  writer->output_stream_map[stream_index] = dst->index;
  return 0;
}

/* Creates the output streams in track order, then attachments, skipping excluded ones */
static int create_output_streams(MediaWriter *writer) {
  const Media *media = writer->media;
  int created_count = 0;

  for (int i = 0; i < media->track_count + media->attachment_count; i++) {
    int stream_index =
        i < media->track_count ? media->track_streams[i] : media->attachment_streams[i - media->track_count];
    if (media->stream_excluded[stream_index])
      continue;

    int status = add_output_stream(writer, stream_index);
    if (status < 0)
      return status;
    created_count++;
  }
  return created_count > 0 ? 0 : AVERROR(EINVAL);
}

static bool source_has_output_stream(const MediaWriter *writer, const MediaSource *source) {
  for (unsigned i = 0; i < source->stream_count; i++) {
    int stream_index = source->stream_map[i];
    if (stream_index >= 0 && writer->output_stream_map[stream_index] >= 0)
      return true;
  }
  return false;
}

/* Enqueues the next packet of source that belongs to a written stream.
 * Returns 1 = packet queued, 0 = end of file, <0 = error. */
static int source_enqueue_packet(const MediaWriter *writer, MediaSource *source) {
  source->is_read_started = true;

  AVPacket *packet = av_packet_alloc();
  if (!packet)
    return AVERROR(ENOMEM);

  int status;
  while ((status = av_read_frame(source->format_ctx, packet)) >= 0) {
    if (packet->stream_index >= 0 && (unsigned)packet->stream_index < source->stream_count) {
      int stream_index = source->stream_map[packet->stream_index];
      if (stream_index >= 0 && writer->output_stream_map[stream_index] >= 0) {
        PacketNode *node = malloc(sizeof(*node));
        if (!node) {
          av_packet_free(&packet);
          return AVERROR(ENOMEM);
        }
        node->packet = packet;
        node->next = NULL;
        if (source->queue_tail)
          source->queue_tail->next = node;
        else
          source->queue_head = node;
        source->queue_tail = node;
        source->queue_count++;
        return 1;
      }
    }
    av_packet_unref(packet);
  }

  av_packet_free(&packet);
  if (status == AVERROR_EOF) {
    source->is_eof = true;
    return 0;
  }
  return status;
}

static int count_queued_stream_packets(const MediaSource *source, int stream_idx) {
  int count = 0;
  for (const PacketNode *node = source->queue_head; node; node = node->next)
    if (node->packet->stream_index == stream_idx)
      count++;
  return count;
}

/* Advances predicted next DTS in AV_TIME_BASE_Q (mirrors fftools ist_dts_update) */
static void advance_next_dts_us(MediaSource *source, AVStream *in_stream, const AVPacket *packet) {
  int stream_idx = packet->stream_index;
  AVCodecParameters *par = in_stream->codecpar;
  int64_t next_us = av_rescale_q(packet->dts, in_stream->time_base, AV_TIME_BASE_Q);

  if (par->codec_type == AVMEDIA_TYPE_AUDIO) {
    if (par->sample_rate > 0) {
      int frame_samples = av_get_audio_frame_duration2(par, packet->size);
      if (frame_samples <= 0)
        frame_samples = par->frame_size;
      if (frame_samples > 0)
        next_us += ((int64_t)AV_TIME_BASE * frame_samples) / par->sample_rate;
      else if (packet->duration > 0)
        next_us += av_rescale_q(packet->duration, in_stream->time_base, AV_TIME_BASE_Q);
    } else if (packet->duration > 0) {
      next_us += av_rescale_q(packet->duration, in_stream->time_base, AV_TIME_BASE_Q);
    }
  } else if (par->codec_type == AVMEDIA_TYPE_VIDEO) {
    if (packet->duration > 0) {
      next_us += av_rescale_q(packet->duration, in_stream->time_base, AV_TIME_BASE_Q);
    } else if (in_stream->avg_frame_rate.num > 0 && in_stream->avg_frame_rate.den > 0) {
      next_us += av_rescale_q(1, av_inv_q(in_stream->avg_frame_rate), AV_TIME_BASE_Q);
    }
  } else if (packet->duration > 0) {
    next_us += av_rescale_q(packet->duration, in_stream->time_base, AV_TIME_BASE_Q);
  }

  source->next_in_dts_us[stream_idx] = next_us;
}

/* Pops the next packet from source and ensures monotonic DTS <= PTS using lookahead for video.
 * Returns 1 = packet ready in source->packet, 0 = end of file, <0 = error. */
static int read_next_packet(const MediaWriter *writer, MediaSource *source) {
  while (!source->queue_head && !source->is_eof) {
    int status = source_enqueue_packet(writer, source);
    if (status < 0)
      return status;
  }
  if (!source->queue_head)
    return 0;

  PacketNode *head_node = source->queue_head;
  AVPacket *head = head_node->packet;
  int stream_idx = head->stream_index;
  AVStream *in_stream = source->format_ctx->streams[stream_idx];
  int64_t last_dts = source->last_in_dts[stream_idx];
  int64_t next_us = source->next_in_dts_us[stream_idx];

  if (head->pts == AV_NOPTS_VALUE && head->dts == AV_NOPTS_VALUE) {
    int64_t fallback = next_us != AV_NOPTS_VALUE ? av_rescale_q(next_us, AV_TIME_BASE_Q, in_stream->time_base)
                                                 : (last_dts != AV_NOPTS_VALUE ? last_dts : 0);
    head->pts = head->dts = fallback;
  } else if (head->pts == AV_NOPTS_VALUE) {
    head->pts = head->dts;
  }

  if (in_stream->codecpar->codec_type == AVMEDIA_TYPE_VIDEO && head->pts != AV_NOPTS_VALUE) {
    int stream_packets = count_queued_stream_packets(source, stream_idx);
    while (stream_packets < REORDER_LOOKAHEAD && source->queue_count < MAX_SOURCE_QUEUE && !source->is_eof) {
      int status = source_enqueue_packet(writer, source);
      if (status < 0)
        return status;
      if (status > 0 && source->queue_tail->packet->stream_index == stream_idx)
        stream_packets++;
    }

    int64_t min_pts = head->pts;
    for (const PacketNode *node = head_node->next; node; node = node->next) {
      if (node->packet->stream_index == stream_idx && node->packet->pts != AV_NOPTS_VALUE &&
          node->packet->pts < min_pts)
        min_pts = node->packet->pts;
    }

    if (head->dts == AV_NOPTS_VALUE || head->dts > min_pts ||
        (last_dts != AV_NOPTS_VALUE && head->dts < last_dts)) {
      head->dts = (last_dts != AV_NOPTS_VALUE && min_pts < last_dts) ? last_dts : min_pts;
    }
  } else {
    if (head->dts == AV_NOPTS_VALUE)
      head->dts = head->pts;
    if (last_dts != AV_NOPTS_VALUE && head->dts < last_dts && last_dts <= head->pts)
      head->dts = last_dts;
  }

  source->last_in_dts[stream_idx] = head->dts;
  advance_next_dts_us(source, in_stream, head);

  source->queue_head = head_node->next;
  if (!source->queue_head)
    source->queue_tail = NULL;
  source->queue_count--;

  av_packet_unref(source->packet);
  av_packet_move_ref(source->packet, head);
  av_packet_free(&head);
  free(head_node);
  return 1;
}

/* Packet timestamp in microseconds, used to order packets across sources */
static int64_t packet_time_us(const MediaSource *source) {
  const AVPacket *packet = source->packet;
  int64_t timestamp = packet->dts != AV_NOPTS_VALUE ? packet->dts : packet->pts;
  if (timestamp == AV_NOPTS_VALUE)
    return 0;
  return av_rescale_q(timestamp, source->format_ctx->streams[packet->stream_index]->time_base,
                      AV_TIME_BASE_Q);
}

/* Picks the source whose pending packet is earliest; *source_out is NULL when all are exhausted */
static int select_next_source(const MediaWriter *writer, MediaSource **source_out,
                              int64_t *timestamp_us_out) {
  Media *media = writer->media;
  *source_out = NULL;

  for (int i = 0; i < media->source_count; i++) {
    MediaSource *source = &media->sources[i];
    if (!source_has_output_stream(writer, source))
      continue;
    if (!source->has_packet && !source->is_eof) {
      int read_result = read_next_packet(writer, source);
      if (read_result < 0)
        return read_result;
      source->has_packet = read_result > 0;
      source->is_eof = read_result == 0;
    }
    if (!source->has_packet)
      continue;

    int64_t timestamp_us = packet_time_us(source);
    if (!*source_out || timestamp_us < *timestamp_us_out) {
      *source_out = source;
      *timestamp_us_out = timestamp_us;
    }
  }
  return 0;
}

/* Rescales packet timestamps and enforces monotonic DTS <= PTS (mirrors fftools mux_fixup_ts) */
static void prepare_packet(MediaWriter *writer, const MediaSource *source) {
  AVPacket *packet = source->packet;
  const AVStream *in_stream = source->format_ctx->streams[packet->stream_index];
  const AVStream *out_stream =
      writer->output_ctx->streams[writer->output_stream_map[source->stream_map[packet->stream_index]]];
  int out_idx = out_stream->index;

  if (out_stream->codecpar->codec_type == AVMEDIA_TYPE_AUDIO && out_stream->codecpar->sample_rate > 0) {
    int duration = av_get_audio_frame_duration2(out_stream->codecpar, packet->size);
    if (duration <= 0)
      duration = out_stream->codecpar->frame_size;
    if (duration < 0)
      duration = 0;

    packet->dts = av_rescale_delta(in_stream->time_base, packet->dts,
                                   (AVRational){1, out_stream->codecpar->sample_rate}, duration,
                                   &writer->ts_rescale_delta_last[out_idx], out_stream->time_base);
    packet->pts = packet->dts;
    packet->duration = av_rescale_q(packet->duration, in_stream->time_base, out_stream->time_base);
  } else {
    av_packet_rescale_ts(packet, in_stream->time_base, out_stream->time_base);
  }

  packet->stream_index = out_idx;
  packet->pos = -1;

  int64_t last_dts = writer->last_mux_dts[out_idx];
  if (packet->dts != AV_NOPTS_VALUE && packet->pts != AV_NOPTS_VALUE && packet->dts > packet->pts) {
    int64_t clamped;
    if (last_dts == AV_NOPTS_VALUE || last_dts < packet->pts)
      clamped = packet->pts;
    else if (last_dts >= packet->dts)
      clamped = packet->dts;
    else
      clamped = last_dts + 1;
    packet->pts = packet->dts = clamped;
  }

  if (packet->dts != AV_NOPTS_VALUE && last_dts != AV_NOPTS_VALUE) {
    int64_t min_dts = last_dts + !(writer->output_ctx->oformat->flags & AVFMT_TS_NONSTRICT);
    if (packet->dts < min_dts) {
      if (packet->pts >= packet->dts)
        packet->pts = FFMAX(packet->pts, min_dts);
      packet->dts = min_dts;
    }
  }

  writer->last_mux_dts[out_idx] = packet->dts;
}

/* Interleaves active sources into the output by timestamp */
static int mux_packets(MediaWriter *writer, MediaProgressCallback on_progress, void *user_data) {
  const Media *media = writer->media;

  /* Progress is measured against the longest active source */
  int64_t total_us = 0;
  int64_t base_us = AV_NOPTS_VALUE;
  for (int i = 0; i < media->source_count; i++) {
    const MediaSource *source = &media->sources[i];
    if (!source_has_output_stream(writer, source))
      continue;
    int64_t duration = source->format_ctx->duration;
    if (duration != AV_NOPTS_VALUE && duration > total_us)
      total_us = duration;
    if (base_us == AV_NOPTS_VALUE && source->format_ctx->start_time != AV_NOPTS_VALUE)
      base_us = source->format_ctx->start_time;
  }
  if (base_us == AV_NOPTS_VALUE)
    base_us = 0;

  int64_t last_report_us = INT64_MIN / 2;
  unsigned long packet_count = 0;

  while (true) {
    MediaSource *source;
    int64_t timestamp_us;
    int status = select_next_source(writer, &source, &timestamp_us);
    if (status < 0)
      return status;
    if (!source)
      break;

    source->has_packet = false;
    prepare_packet(writer, source);
    status = av_interleaved_write_frame(writer->output_ctx, source->packet);
    av_packet_unref(source->packet);
    if (status < 0)
      return status;

    packet_count++;
    if (on_progress &&
        (timestamp_us - last_report_us >= PROGRESS_STEP_US || packet_count % PROGRESS_PACKETS == 0)) {
      int64_t done_us = timestamp_us - base_us;
      if (done_us < 0)
        done_us = 0;
      if (total_us > 0 && done_us > total_us)
        done_us = total_us;

      last_report_us = timestamp_us;
      if (on_progress(done_us, total_us, user_data))
        return AVERROR_EXIT;
    }
  }

  if (on_progress && total_us > 0)
    on_progress(total_us, total_us, user_data);
  return 0;
}

static int write_output_fd(Media *media, int fd, const char *muxer_name, int single_stream_index,
                           bool copy_container_meta, const char *operation, MediaProgressCallback on_progress,
                           void *user_data) {
  if (!media || fd < 0 || is_output_same_as_input(media, fd))
    return AVERROR(EINVAL);

  const AVFormatContext *input_ctx = media->format_ctx;
  MediaWriter writer = {.media = media};
  int status = AVERROR(ENOMEM);

  writer.output_stream_map = malloc((input_ctx->nb_streams + 1) * sizeof(int));
  writer.last_mux_dts = malloc((input_ctx->nb_streams + 1) * sizeof(int64_t));
  writer.ts_rescale_delta_last = malloc((input_ctx->nb_streams + 1) * sizeof(int64_t));
  if (!writer.output_stream_map || !writer.last_mux_dts || !writer.ts_rescale_delta_last)
    goto end;
  for (unsigned i = 0; i <= input_ctx->nb_streams; i++) {
    writer.output_stream_map[i] = -1;
    writer.last_mux_dts[i] = AV_NOPTS_VALUE;
    writer.ts_rescale_delta_last[i] = AV_NOPTS_VALUE;
  }

  status = reset_sources(media);
  if (status < 0)
    goto end;
  status = avformat_alloc_output_context2(&writer.output_ctx, NULL, muxer_name, NULL);
  if (status < 0)
    goto end;
  status = single_stream_index >= 0 ? add_output_stream(&writer, single_stream_index)
                                    : create_output_streams(&writer);
  if (status < 0)
    goto end;
  if (copy_container_meta) {
    status = av_dict_copy(&writer.output_ctx->metadata, input_ctx->metadata, 0);
    if (status < 0)
      goto end;
    status = copy_chapters(input_ctx, writer.output_ctx);
    if (status < 0)
      goto end;
  }

  /* From here the output file is modified, so failures truncate it */
  status = fd_io_open(&writer.io, fd, true);
  if (status < 0)
    goto end;
  writer.output_ctx->pb = writer.io->avio;
  writer.output_ctx->flags |= AVFMT_FLAG_CUSTOM_IO;

  status = avformat_write_header(writer.output_ctx, NULL);
  if (status < 0)
    goto end;
  writer.is_header_written = true;

  status = mux_packets(&writer, on_progress, user_data);

end:
  if (writer.is_header_written) {
    int trailer_status = av_write_trailer(writer.output_ctx);
    if (status >= 0 && trailer_status < 0)
      status = trailer_status;
  }
  if (writer.io) {
    avio_flush(writer.io->avio);
    if (status < 0 && writer.io->avio->seekable) {
      (void)lseek(writer.io->fd, 0, SEEK_SET);
      (void)ftruncate(writer.io->fd, 0);
    }
    fd_io_close(&writer.io);
  }
  if (writer.output_ctx) {
    writer.output_ctx->pb = NULL;
    avformat_free_context(writer.output_ctx);
  }
  for (int i = 0; i < media->source_count; i++)
    source_clear_queue(&media->sources[i]);
  free(writer.ts_rescale_delta_last);
  free(writer.last_mux_dts);
  free(writer.output_stream_map);

  if (status == AVERROR_EXIT)
    LOG_INFO("%s cancelled", operation);
  else if (status < 0)
    log_failure(operation, status);
  return status;
}

int media_write_fd(Media *media, int fd, MediaProgressCallback on_progress, void *user_data) {
  return write_output_fd(media, fd, "matroska", -1, true, "write", on_progress, user_data);
}

int media_extract_track_fd(Media *media, int track_index, int fd, MediaProgressCallback on_progress,
                           void *user_data) {
  const AVStream *stream = track_stream(media, track_index);
  if (!stream)
    return AVERROR(EINVAL);

  const char *muxer_name = NULL;
  const char *extension = NULL;
  resolve_track_extract_format(stream, &muxer_name, &extension);
  return write_output_fd(media, fd, muxer_name, stream->index, false, "extract track", on_progress,
                         user_data);
}
