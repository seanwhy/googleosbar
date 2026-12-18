#define _POSIX_C_SOURCE 200809L

#include "trigger.h"

#include <ctype.h>
#include <errno.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

static int run_cmd_capture(const char *const argv[], char *out, size_t out_cap) {
    int pipefd[2];
    if (pipe(pipefd) < 0) {
        return -1;
    }

    pid_t pid = fork();
    if (pid < 0) {
        close(pipefd[0]);
        close(pipefd[1]);
        return -1;
    }
    if (pid == 0) {
        close(pipefd[0]);
        dup2(pipefd[1], STDOUT_FILENO);
        dup2(pipefd[1], STDERR_FILENO);
        close(pipefd[1]);
        execvp(argv[0], (char *const *)argv);
        _exit(127);
    }

    close(pipefd[1]);
    size_t total = 0;
    if (out && out_cap > 0) {
        while (total + 1 < out_cap) {
            ssize_t n = read(pipefd[0], out + total, out_cap - 1 - total);
            if (n < 0) {
                if (errno == EINTR) continue;
                break;
            }
            if (n == 0) break;
            total += (size_t)n;
        }
        out[total] = '\0';
    }
    close(pipefd[0]);

    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {
    }
    return WIFEXITED(status) ? WEXITSTATUS(status) : -1;
}

static char *trim_ws(char *s) {
    while (*s && isspace((unsigned char)*s)) s++;
    size_t len = strlen(s);
    while (len > 0 && isspace((unsigned char)s[len - 1])) {
        s[--len] = '\0';
    }
    return s;
}

static int parse_int_strict(const char *s, long *out) {
    char *end = NULL;
    errno = 0;
    long v = strtol(s, &end, 10);
    if (errno != 0 || end == s) {
        return -1;
    }
    *out = v;
    return 0;
}

int trigger_wmshell_fire(int desktop_delta) {
    if (desktop_delta == 0) {
        return 0;
    }

    char active_buf[256] = {0};
    char all_buf[1024] = {0};

    /* NOTE: Command name is strictly getActiveDeskId (never getActivateDeskId). */
    const char *argv_active[] = {"wm", "shell", "desktopmode", "getActiveDeskId", "0", NULL};
    if (run_cmd_capture(argv_active, active_buf, sizeof(active_buf)) != 0) {
        return -1;
    }
    const char *argv_all[] = {"wm", "shell", "desktopmode", "getAllDeskIds", "0", NULL};
    if (run_cmd_capture(argv_all, all_buf, sizeof(all_buf)) != 0) {
        return -1;
    }

    char *active_str = trim_ws(active_buf);
    long active_id = -1;
    if (parse_int_strict(active_str, &active_id) != 0) {
        return -1;
    }

    long ids[64];
    int count = 0;
    char *saveptr = NULL;
    for (char *tok = strtok_r(all_buf, ", \t\r\n[]", &saveptr);
         tok != NULL && count < 64;
         tok = strtok_r(NULL, ", \t\r\n[]", &saveptr)) {
        char *cleaned = trim_ws(tok);
        if (*cleaned == '\0') {
            continue;
        }
        long id = -1;
        if (parse_int_strict(cleaned, &id) == 0 && id >= 0) {
            ids[count++] = id;
        }
    }

    if (count < 2) {
        return 0;
    }

    int active_idx = -1;
    for (int i = 0; i < count; ++i) {
        if (ids[i] == active_id) {
            active_idx = i;
            break;
        }
    }
    if (active_idx < 0) {
        return -1;
    }

    int target_idx = active_idx + (desktop_delta > 0 ? 1 : -1);
    if (target_idx < 0 || target_idx >= count) {
        return 0;
    }

    char target_arg[32];
    snprintf(target_arg, sizeof(target_arg), "%ld", ids[target_idx]);
    const char *argv_act[] = {"wm", "shell", "desktopmode", "activateDesk", target_arg, NULL};
    char out[256] = {0};
    return (run_cmd_capture(argv_act, out, sizeof(out)) == 0) ? 0 : -1;
}
