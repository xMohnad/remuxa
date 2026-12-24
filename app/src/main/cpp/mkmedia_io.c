#include "mkmedia_internal.h"
#include "mkmedia_log.h"

#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

void media_strerror(int err, char *buffer, size_t buffer_size) {
  if (buffer && buffer_size > 0)
    av_strerror(err, buffer, buffer_size);
}

void log_failure(const char *operation, int err) {
  char message[MEDIA_ERROR_MAX];
  media_strerror(err, message, sizeof(message));
  LOG_ERROR("%s failed: %s (%d)", operation, message, err);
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

int fd_write_all(int fd, const uint8_t *buffer, size_t size) {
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

void fd_io_close(FdIo **io_ptr) {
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
int fd_io_open(FdIo **io_out, int fd, bool is_writable) {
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
int read_fd_bytes(int fd, uint8_t **data_out, size_t *size_out) {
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
