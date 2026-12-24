#include "mkmedia_internal.h"
#include "mkmedia_log.h"

#include <libavutil/mathematics.h>
#include <limits.h>
#include <stdlib.h>
#include <sys/stat.h>
#include <unistd.h>

/* Minimum media time between progress reports */
#define PROGRESS_STEP_US 250000
/* Report at least every N packets, even when timestamps do not advance */
#define PROGRESS_PACKETS 512
/* Maximum B-frame reorder depth in H.264/HEVC DPB */
#define REORDER_LOOKAHEAD 16
/* Safety bound on buffered packets per source while looking ahead */
#define MAX_SOURCE_QUEUE 512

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
