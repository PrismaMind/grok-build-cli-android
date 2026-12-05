/* Records write(1) and write(2) in the order they happen.
 * mksh line-buffers stdout only when isatty(1) is true. A pipe is not a
 * tty, so the shell holds stdout until it exits and the two pipes can no
 * longer show which line was first. Lying about isatty(1) for /system/bin/sh
 * makes the shell flush each line. Other programs keep a real isatty and
 * get line-buffered stdio from the constructor, so their own isatty stays
 * a pipe. The log is the order the agent reads.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <sys/file.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>
#include <sys/uio.h>

static int log_fd = -2;
static int ids_ready = 0;
static unsigned long long out_dev, out_ino, err_dev, err_ino;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static __thread int in_hook;
static ssize_t (*real_write)(int, const void *, size_t);
static ssize_t (*real_write_chk)(int, const void *, size_t, size_t);
static ssize_t (*real_writev)(int, const struct iovec *, int);
static int (*real_isatty)(int);

static int is_shell(void) {
    char path[64];
    ssize_t n = readlink("/proc/self/exe", path, sizeof(path) - 1);
    if (n < 0) return 0;
    path[n] = 0;
    return strcmp(path, "/system/bin/sh") == 0;
}

static int open_log(void) {
    if (log_fd != -2) return log_fd;
    const char *path = getenv("GROK_ORDER_LOG");
    if (path == NULL || path[0] == 0) {
        log_fd = -1;
        return -1;
    }
    log_fd = open(path, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0600);
    return log_fd;
}

/* Remember the pipes as the process inherited them. A later `>&2` or `2>&1`
 * keeps the fd number and swaps the pipe, including in a child. The stream
 * is whichever original pipe this fd points at now.
 */
static void set_id(const char *name, unsigned long long value) {
    char buf[32];
    snprintf(buf, sizeof(buf), "%llu", value);
    setenv(name, buf, 1);
}

static unsigned long long id_env(const char *name) {
    const char *value = getenv(name);
    if (value == NULL || value[0] == 0) return 0;
    return strtoull(value, NULL, 10);
}

static void remember_pipes(void) {
    if (getenv("GROK_OUT_INO") != NULL) {
        out_dev = id_env("GROK_OUT_DEV");
        out_ino = id_env("GROK_OUT_INO");
        err_dev = id_env("GROK_ERR_DEV");
        err_ino = id_env("GROK_ERR_INO");
        ids_ready = out_ino != 0 && err_ino != 0;
        return;
    }
    struct stat out_st, err_st;
    if (fstat(1, &out_st) != 0 || fstat(2, &err_st) != 0) return;
    out_dev = (unsigned long long)out_st.st_dev;
    out_ino = (unsigned long long)out_st.st_ino;
    err_dev = (unsigned long long)err_st.st_dev;
    err_ino = (unsigned long long)err_st.st_ino;
    set_id("GROK_OUT_DEV", out_dev);
    set_id("GROK_OUT_INO", out_ino);
    set_id("GROK_ERR_DEV", err_dev);
    set_id("GROK_ERR_INO", err_ino);
    ids_ready = 1;
}

static int stream_of(int fd) {
    if (!ids_ready) return fd == 1 || fd == 2 ? fd : 0;
    struct stat st;
    if (fstat(fd, &st) != 0) return 0;
    unsigned long long dev = (unsigned long long)st.st_dev;
    unsigned long long ino = (unsigned long long)st.st_ino;
    if (dev == err_dev && ino == err_ino) return 2;
    if (dev == out_dev && ino == out_ino) return 1;
    return 0;
}

static void record(int fd, const void *buf, size_t n) {
    int stream = stream_of(fd);
    if ((stream != 1 && stream != 2) || n == 0 || buf == NULL) return;
    int out = open_log();
    if (out < 0) return;
    uint8_t hdr[5];
    uint32_t len = n > 0xffffffffu ? 0xffffffffu : (uint32_t)n;
    hdr[0] = (uint8_t)stream;
    memcpy(hdr + 1, &len, 4);
    pthread_mutex_lock(&lock);
    if (flock(out, LOCK_EX) == 0) {
        syscall(__NR_write, out, hdr, 5);
        syscall(__NR_write, out, buf, n);
        flock(out, LOCK_UN);
    }
    pthread_mutex_unlock(&lock);
}

__attribute__((constructor))
static void grok_order_init(void) {
    const char *path = getenv("GROK_ORDER_LOG");
    if (is_shell() && path != NULL && path[0] != 0 && getenv("GROK_ORDER_READY") == NULL) {
        int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
        if (fd >= 0) close(fd);
        setenv("GROK_ORDER_READY", "1", 1);
    }
    remember_pipes();
    setvbuf(stdout, NULL, _IOLBF, 0);
}

ssize_t write(int fd, const void *buf, size_t n) {
    if (in_hook) {
        if (real_write == NULL) return syscall(__NR_write, fd, buf, n);
        return real_write(fd, buf, n);
    }
    in_hook = 1;
    if (real_write == NULL) real_write = dlsym(RTLD_NEXT, "write");
    record(fd, buf, n);
    ssize_t wrote = real_write(fd, buf, n);
    in_hook = 0;
    return wrote;
}

ssize_t __write_chk(int fd, const void *buf, size_t n, size_t buflen) {
    if (in_hook) {
        if (real_write_chk == NULL) return syscall(__NR_write, fd, buf, n);
        return real_write_chk(fd, buf, n, buflen);
    }
    in_hook = 1;
    if (real_write_chk == NULL) real_write_chk = dlsym(RTLD_NEXT, "__write_chk");
    record(fd, buf, n);
    ssize_t wrote = real_write_chk(fd, buf, n, buflen);
    in_hook = 0;
    return wrote;
}

ssize_t writev(int fd, const struct iovec *iov, int count) {
    if (in_hook) {
        if (real_writev == NULL) return syscall(__NR_writev, fd, iov, count);
        return real_writev(fd, iov, count);
    }
    in_hook = 1;
    if (real_writev == NULL) real_writev = dlsym(RTLD_NEXT, "writev");
    for (int i = 0; i < count; i++) record(fd, iov[i].iov_base, iov[i].iov_len);
    ssize_t wrote = real_writev(fd, iov, count);
    in_hook = 0;
    return wrote;
}

int isatty(int fd) {
    if (real_isatty == NULL) real_isatty = dlsym(RTLD_NEXT, "isatty");
    if (fd == 1 && is_shell()) return 1;
    return real_isatty(fd);
}
