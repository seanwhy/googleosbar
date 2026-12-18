#define _POSIX_C_SOURCE 200809L

#include "trigger.h"

#include <errno.h>
#include <sys/wait.h>
#include <unistd.h>

int trigger_keycombo_fire(int desktop_delta) {
    if (desktop_delta == 0) {
        return 0;
    }
    /* Android KeyEvent codes: META_LEFT=117, CTRL_LEFT=113, LEFT_BRACKET=71, RIGHT_BRACKET=72 */
    const char *bracket = (desktop_delta > 0) ? "72" : "71";
    const char *const argv[] = {"input", "keycombination", "117", "113", bracket, NULL};

    pid_t pid = fork();
    if (pid < 0) {
        return -1;
    }
    if (pid == 0) {
        execvp(argv[0], (char *const *)argv);
        _exit(127);
    }

    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {
    }
    return (WIFEXITED(status) && WEXITSTATUS(status) == 0) ? 0 : -1;
}
