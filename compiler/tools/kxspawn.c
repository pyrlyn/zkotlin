/* Process and file helpers for the kxbindgen driver. ZKotlin user programs can read files
 * (fopen/fread) but cannot write files, spawn a process, or resolve a path. This file is linked
 * only into the generator, not into the compiler. */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <spawn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

/* realpath(3) needs a buffer of at least PATH_MAX (4096 on Linux, 1024 on macOS). */
#define KX_PATH_CAP 4096
#define KX_FILE_MODE 0644
/* Spawn failure and a non-exit wait status. Distinct from a compiler's own status. */
#define KX_FAIL 127
/* Clang's argument vector, plus the trailing NULL. */
#define KX_MAX_ARGS 256

extern char **environ;

/* blob is a NUL-terminated path followed by [n] bytes of content. Returns 0 or -1. */
int kx_write(const char *blob, long n) {
    const char *path = blob;
    const char *data = blob + strlen(blob) + 1;
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC, KX_FILE_MODE);
    if (fd < 0) return -1;
    long off = 0;
    while (off < n) {
        ssize_t w = write(fd, data + off, (size_t)(n - off));
        if (w < 0) {
            if (errno == EINTR) continue;
            close(fd);
            return -1;
        }
        off += (long)w;
    }
    if (close(fd) != 0) return -1;
    return 0;
}

/* blob is a NUL-terminated path followed by KX_PATH_CAP bytes. Writes the resolved path there. */
int kx_realpath(char *blob) {
    char *path = blob;
    char *out = blob + strlen(blob) + 1;
    if (realpath(path, out) == NULL) return -1;
    return 0;
}

void kx_eprint(const char *s) {
    fputs(s, stderr);
    fflush(stderr);
}

void kx_unlink(const char *path) { unlink(path); }

void kx_exit(int code) { exit(code); }

/* blob is [nargs] NUL-terminated arguments, then the stdout path, then the stderr path.
 * stdin is /dev/null. Returns the child's exit code, or KX_FAIL. */
int kx_capture(const char *blob, int nargs) {
    if (nargs < 1 || nargs > KX_MAX_ARGS) return KX_FAIL;
    char *argv[KX_MAX_ARGS + 1];
    const char *p = blob;
    for (int i = 0; i < nargs; i++) {
        argv[i] = (char *)p;
        p += strlen(p) + 1;
    }
    argv[nargs] = NULL;
    const char *out_path = p;
    p += strlen(p) + 1;
    const char *err_path = p;

    int in_fd = open("/dev/null", O_RDONLY);
    int out_fd = open(out_path, O_WRONLY | O_CREAT | O_TRUNC, KX_FILE_MODE);
    int err_fd = open(err_path, O_WRONLY | O_CREAT | O_TRUNC, KX_FILE_MODE);
    if (in_fd < 0 || out_fd < 0 || err_fd < 0) {
        if (in_fd >= 0) close(in_fd);
        if (out_fd >= 0) close(out_fd);
        if (err_fd >= 0) close(err_fd);
        return KX_FAIL;
    }

    posix_spawn_file_actions_t fa;
    if (posix_spawn_file_actions_init(&fa) != 0) {
        close(in_fd);
        close(out_fd);
        close(err_fd);
        return KX_FAIL;
    }
    int rc = KX_FAIL;
    if (posix_spawn_file_actions_adddup2(&fa, in_fd, STDIN_FILENO) == 0 &&
        posix_spawn_file_actions_adddup2(&fa, out_fd, STDOUT_FILENO) == 0 &&
        posix_spawn_file_actions_adddup2(&fa, err_fd, STDERR_FILENO) == 0 &&
        posix_spawn_file_actions_addclose(&fa, in_fd) == 0 &&
        posix_spawn_file_actions_addclose(&fa, out_fd) == 0 &&
        posix_spawn_file_actions_addclose(&fa, err_fd) == 0) {
        pid_t pid;
        if (posix_spawnp(&pid, argv[0], &fa, NULL, argv, environ) == 0) {
            int status = 0;
            if (waitpid(pid, &status, 0) == pid && WIFEXITED(status)) rc = WEXITSTATUS(status);
        }
    }
    posix_spawn_file_actions_destroy(&fa);
    close(in_fd);
    close(out_fd);
    close(err_fd);
    return rc;
}
