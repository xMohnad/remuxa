#ifndef MKMEDIA_INTERNAL_H
#define MKMEDIA_INTERNAL_H

#include "mkmedia.h"

#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <sys/types.h>

_Static_assert(sizeof(off_t) == 8, "64-bit off_t is required for large MKV files");

#define IO_BUFFER_SIZE 32768
/* Upper bound for in-memory attachment imports to prevent OOM on Android */
#define MAX_ATTACHMENT_SIZE (128LL * 1024 * 1024)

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

/* mkmedia_io.c */
void log_failure(const char *operation, int err);
int fd_write_all(int fd, const uint8_t *buffer, size_t size);
int fd_io_open(FdIo **io_out, int fd, bool is_writable);
void fd_io_close(FdIo **io_ptr);
int read_fd_bytes(int fd, uint8_t **data_out, size_t *size_out);

/* mkmedia_edit.c */
int grow_array(void **ptr, size_t count, size_t element_size);
AVStream *track_stream(const Media *media, int track_index);
int clone_stream(AVFormatContext *format_ctx, const AVStream *src, AVStream **stream_out);
int copy_chapters(const AVFormatContext *input_ctx, AVFormatContext *output_ctx);
void source_clear_queue(MediaSource *source);

#endif
