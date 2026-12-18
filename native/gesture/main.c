#define _POSIX_C_SOURCE 200809L

#include "evdev_reader.h"
#include "gesture_engine.h"
#include "trigger.h"

#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static volatile sig_atomic_t g_stop = 0;
static int g_sig_pipe[2] = {-1, -1};

static void on_signal(int sig) {
    (void)sig;
    g_stop = 1;
    if (g_sig_pipe[1] >= 0) {
        char b = 1;
        ssize_t ignored = write(g_sig_pipe[1], &b, 1);
        (void)ignored;
    }
}

static void print_usage(const char *prog) {
    fprintf(stderr,
        "Usage: %s [options]\n"
        "  --device <path>        Explicit evdev device path (auto-discovered if omitted)\n"
        "  --backend <name>       uinput (default) | wmshell | keycombo\n"
        "  --min-swipe-mm <f>     Minimum displacement in mm (default 16.0)\n"
        "  --edge-margin-mm <f>   Entry edge exclusion margin in mm (default 6.0)\n"
        "  --axis-lock <f>        Axis lock ratio (default 1.6)\n"
        "  --arm-stable-ms <ms>   4-finger candidate stability window in ms (default 25)\n"
        "  --drop-grace-ms <ms>   1-finger micro-drop grace in ARMED in ms (default 60)\n"
        "  --natural <0|1>        Natural direction mapping (default 1)\n"
        "  --vertical <0|1>       Enable 4-finger up/down trigger (default 0)\n"
        "  --dry-run              Recognize gestures without firing trigger backend\n"
        "  --probe                List candidate MT-B touchpad devices and exit\n"
        "  --replay <file>        Replay a getevent -lt fixture file and exit\n"
        "  --verbose, -v          Print verbose trigger info\n"
        "  --help, -h             Show this help\n",
        prog
    );
}

static trigger_backend_t parse_backend(const char *name) {
    if (strcmp(name, "wmshell") == 0) return TRIGGER_BACKEND_WMSHELL;
    if (strcmp(name, "keycombo") == 0) return TRIGGER_BACKEND_KEYCOMBO;
    return TRIGGER_BACKEND_UINPUT;
}

static uint16_t parse_ev_type_txt(const char *s) {
    if (strcmp(s, "EV_SYN") == 0) return GB_EV_SYN;
    if (strcmp(s, "EV_KEY") == 0) return GB_EV_KEY;
    if (strcmp(s, "EV_ABS") == 0) return GB_EV_ABS;
    return 0xffffu;
}

static uint16_t parse_ev_code_txt(uint16_t type, const char *s) {
    if (type == GB_EV_SYN) {
        if (strcmp(s, "SYN_REPORT") == 0) return GB_SYN_REPORT;
        if (strcmp(s, "SYN_DROPPED") == 0) return GB_SYN_DROPPED;
    } else if (type == GB_EV_ABS) {
        if (strcmp(s, "ABS_MT_SLOT") == 0) return GB_ABS_MT_SLOT;
        if (strcmp(s, "ABS_MT_POSITION_X") == 0) return GB_ABS_MT_POSITION_X;
        if (strcmp(s, "ABS_MT_POSITION_Y") == 0) return GB_ABS_MT_POSITION_Y;
        if (strcmp(s, "ABS_MT_TRACKING_ID") == 0) return GB_ABS_MT_TRACKING_ID;
        if (strcmp(s, "ABS_MT_PRESSURE") == 0) return GB_ABS_MT_PRESSURE;
    }
    return 0xffffu;
}

static int run_probe(void) {
    evdev_device_info_t devs[16];
    int n = evdev_probe_touchpads(devs, 16);
    if (n <= 0) {
        printf("No MT-B touchpad devices accessible.\n");
        return 1;
    }
    for (int i = 0; i < n; ++i) {
        printf("%s: name=\"%s\" slots=%d X=[%d..%d] res=%.1f Y=[%d..%d] res=%.1f score=%d\n",
            devs[i].path, devs[i].name, devs[i].max_slots,
            devs[i].min_x, devs[i].max_x, devs[i].res_x,
            devs[i].min_y, devs[i].max_y, devs[i].res_y,
            devs[i].score);
    }
    return 0;
}

static int run_replay(const char *path, const gesture_config_t *cfg) {
    FILE *fp = fopen(path, "r");
    if (!fp) {
        perror("fopen");
        return 1;
    }
    gesture_engine_t eng;
    gesture_engine_init(&eng, cfg);

    char line[512];
    int count = 0;
    while (fgets(line, sizeof(line), fp) != NULL) {
        char *lb = strchr(line, '[');
        char *rb = lb ? strchr(lb, ']') : NULL;
        if (!lb || !rb) continue;
        unsigned long long sec = 0;
        unsigned long usec = 0;
        if (sscanf(lb + 1, "%llu.%lu", &sec, &usec) != 2) continue;
        uint64_t ts_us = (uint64_t)sec * 1000000ULL + (uint64_t)usec;
        char *colon = strchr(rb + 1, ':');
        if (!colon) continue;
        char t[64] = {0}, c[64] = {0}, v[64] = {0};
        if (sscanf(colon + 1, "%63s %63s %63s", t, c, v) != 3) continue;
        uint16_t ev_t = parse_ev_type_txt(t);
        if (ev_t == 0xffffu) continue;
        uint16_t ev_c = parse_ev_code_txt(ev_t, c);
        if (ev_c == 0xffffu) continue;
        int32_t ival = (int32_t)(uint32_t)strtoul(v, NULL, 16);
        gesture_result_t r = gesture_engine_feed_event(&eng, ts_us, ev_t, ev_c, ival);
        if (r.triggered) {
            count++;
            printf("TRIGGER #%d: %s dx=%.1fmm dy=%.1fmm ts=%llu\n",
                count, gesture_type_name(r.gesture), r.dx_mm, r.dy_mm, (unsigned long long)r.timestamp_us);
        }
    }
    fclose(fp);
    printf("Replay finished: %d trigger(s)\n", count);
    return 0;
}

int main(int argc, char **argv) {
    gesture_config_t cfg;
    gesture_config_init_defaults(&cfg);

    const char *device_path = NULL;
    const char *replay_path = NULL;
    bool dry_run = false;
    bool probe_only = false;
    bool verbose = false;

    for (int i = 1; i < argc; ++i) {
        if (strcmp(argv[i], "--help") == 0 || strcmp(argv[i], "-h") == 0) {
            print_usage(argv[0]);
            return 0;
        } else if (strcmp(argv[i], "--probe") == 0) {
            probe_only = true;
        } else if (strcmp(argv[i], "--dry-run") == 0) {
            dry_run = true;
        } else if (strcmp(argv[i], "--verbose") == 0 || strcmp(argv[i], "-v") == 0) {
            verbose = true;
        } else if (strcmp(argv[i], "--device") == 0 && i + 1 < argc) {
            device_path = argv[++i];
        } else if (strcmp(argv[i], "--backend") == 0 && i + 1 < argc) {
            cfg.backend = parse_backend(argv[++i]);
        } else if (strcmp(argv[i], "--min-swipe-mm") == 0 && i + 1 < argc) {
            cfg.min_swipe_mm = strtof(argv[++i], NULL);
        } else if (strcmp(argv[i], "--edge-margin-mm") == 0 && i + 1 < argc) {
            cfg.edge_margin_mm = strtof(argv[++i], NULL);
        } else if (strcmp(argv[i], "--axis-lock") == 0 && i + 1 < argc) {
            cfg.axis_lock_ratio = strtof(argv[++i], NULL);
        } else if (strcmp(argv[i], "--arm-stable-ms") == 0 && i + 1 < argc) {
            cfg.arm_stable_ms = atoi(argv[++i]);
        } else if (strcmp(argv[i], "--drop-grace-ms") == 0 && i + 1 < argc) {
            cfg.drop_grace_ms = atoi(argv[++i]);
        } else if (strcmp(argv[i], "--natural") == 0 && i + 1 < argc) {
            cfg.natural_direction = (atoi(argv[++i]) != 0);
        } else if (strcmp(argv[i], "--vertical") == 0 && i + 1 < argc) {
            cfg.vertical_enabled = (atoi(argv[++i]) != 0);
        } else if (strcmp(argv[i], "--replay") == 0 && i + 1 < argc) {
            replay_path = argv[++i];
        } else {
            fprintf(stderr, "Unknown option: %s\n", argv[i]);
            print_usage(argv[0]);
            return 2;
        }
    }

    if (probe_only) {
        return run_probe();
    }
    if (replay_path) {
        return run_replay(replay_path, &cfg);
    }

    evdev_device_info_t info;
    memset(&info, 0, sizeof(info));
    if (device_path) {
        if (evdev_inspect_device(device_path, &info) != 0) {
            fprintf(stderr, "Device is not an accessible MT-B touchpad: %s\n", device_path);
            return 1;
        }
    } else {
        if (evdev_find_best_touchpad(&info) != 0) {
            fprintf(stderr, "No MT-B touchpad found under /dev/input/event*\n");
            return 1;
        }
    }
    evdev_apply_absinfo_to_config(&info, &cfg);

    if (pipe(g_sig_pipe) == 0) {
        fcntl(g_sig_pipe[0], F_SETFL, O_NONBLOCK | O_CLOEXEC);
        fcntl(g_sig_pipe[1], F_SETFL, O_NONBLOCK | O_CLOEXEC);
    }
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = on_signal;
    sigemptyset(&sa.sa_mask);
    sigaction(SIGINT, &sa, NULL);
    sigaction(SIGTERM, &sa, NULL);
    sigaction(SIGHUP, &sa, NULL);

    int evfd = evdev_open_non_exclusive(info.path);
    if (evfd < 0) {
        fprintf(stderr, "Failed to open %s: %s\n", info.path, strerror(errno));
        return 1;
    }

    trigger_ctx_t *trig = NULL;
    if (!dry_run) {
        trig = trigger_create(cfg.backend);
        if (!trig) {
            fprintf(stderr, "Failed to initialize trigger backend (%d): %s\n",
                (int)cfg.backend, strerror(errno));
            close(evfd);
            return 1;
        }
    }

    gesture_engine_t eng;
    gesture_engine_init(&eng, &cfg);

    printf("gb_gesture_d listening (non-exclusive) on %s (\"%s\"), slots=%d, res=%.1f, backend=%s\n",
        info.path, info.name, info.max_slots, cfg.res_x,
        dry_run ? "dry-run" :
        (cfg.backend == TRIGGER_BACKEND_WMSHELL ? "wmshell" :
         cfg.backend == TRIGGER_BACKEND_KEYCOMBO ? "keycombo" : "uinput"));
    fflush(stdout);

    struct pollfd pfds[2];
    pfds[0].fd = evfd;
    pfds[0].events = POLLIN;
    pfds[1].fd = g_sig_pipe[0];
    pfds[1].events = POLLIN;

    while (!g_stop) {
        int nfds = (g_sig_pipe[0] >= 0) ? 2 : 1;
        int rc = poll(pfds, (nfds_t)nfds, -1);
        if (rc < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (nfds > 1 && (pfds[1].revents & POLLIN)) {
            break;
        }
        if (pfds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) {
            fprintf(stderr, "Touchpad disconnected or poll error\n");
            break;
        }
        if (pfds[0].revents & POLLIN) {
            struct input_event evs[64];
            for (;;) {
                ssize_t n = read(evfd, evs, sizeof(evs));
                if (n < 0) {
                    if (errno == EAGAIN || errno == EWOULDBLOCK) break;
                    if (errno == EINTR) continue;
                    g_stop = 1;
                    break;
                }
                if (n == 0) {
                    g_stop = 1;
                    break;
                }
                size_t count = (size_t)n / sizeof(struct input_event);
                for (size_t i = 0; i < count; ++i) {
                    uint64_t ts_us = (uint64_t)evs[i].input_event_sec * 1000000ULL +
                                     (uint64_t)evs[i].input_event_usec;
                    gesture_result_t r = gesture_engine_feed_event(
                        &eng, ts_us, evs[i].type, evs[i].code, evs[i].value);
                    if (r.triggered) {
                        int fire_rc = dry_run ? 0 : trigger_fire(trig, r.gesture, cfg.natural_direction);
                        if (verbose || dry_run || fire_rc != 0) {
                            printf("gesture=%s dx=%.1fmm dy=%.1fmm fire_rc=%d\n",
                                gesture_type_name(r.gesture), r.dx_mm, r.dy_mm, fire_rc);
                            fflush(stdout);
                        }
                    }
                }
            }
        }
    }

    if (trig) {
        trigger_destroy(trig);
    }
    close(evfd);
    if (g_sig_pipe[0] >= 0) close(g_sig_pipe[0]);
    if (g_sig_pipe[1] >= 0) close(g_sig_pipe[1]);
    printf("gb_gesture_d exited cleanly (triggers=%llu).\n", (unsigned long long)eng.trigger_count);
    return 0;
}
