#define _POSIX_C_SOURCE 200809L

#include "trigger.h"

#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

struct trigger_ctx {
    trigger_backend_t backend;
    int uinput_fd;
    pthread_mutex_t lock;
};

static void sleep_ms(long ms) {
    struct timespec ts;
    ts.tv_sec = ms / 1000;
    ts.tv_nsec = (ms % 1000) * 1000000L;
    while (nanosleep(&ts, &ts) == -1 && errno == EINTR) {
    }
}

static int write_ev(int fd, uint16_t type, uint16_t code, int32_t value) {
    struct input_event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = type;
    ev.code = code;
    ev.value = value;
    ssize_t n = write(fd, &ev, sizeof(ev));
    return (n == (ssize_t)sizeof(ev)) ? 0 : -1;
}

static int sync_ev(int fd) {
    return write_ev(fd, EV_SYN, SYN_REPORT, 0);
}

int trigger_resolve_desktop_delta(gesture_type_t gesture, bool natural_direction) {
    if (gesture == GESTURE_SWIPE_LEFT) {
        return natural_direction ? +1 : -1;
    }
    if (gesture == GESTURE_SWIPE_RIGHT) {
        return natural_direction ? -1 : +1;
    }
    return 0;
}

int trigger_uinput_open(int *fd_out) {
    if (!fd_out) {
        return -1;
    }
    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) {
        return -1;
    }

    /* Strictly register ONLY EV_KEY + {KEY_LEFTMETA, KEY_LEFTCTRL, KEY_LEFTBRACE, KEY_RIGHTBRACE}.
       Never register KEY_A..Z, EV_REP, or mouse/touchpad axes. */
    if (ioctl(fd, UI_SET_EVBIT, EV_KEY) < 0 ||
        ioctl(fd, UI_SET_KEYBIT, KEY_LEFTMETA) < 0 ||
        ioctl(fd, UI_SET_KEYBIT, KEY_LEFTCTRL) < 0 ||
        ioctl(fd, UI_SET_KEYBIT, KEY_LEFTBRACE) < 0 ||
        ioctl(fd, UI_SET_KEYBIT, KEY_RIGHTBRACE) < 0) {
        close(fd);
        return -1;
    }

    struct uinput_setup usetup;
    memset(&usetup, 0, sizeof(usetup));
    usetup.id.bustype = BUS_VIRTUAL;
    usetup.id.vendor = 0x0001;
    usetup.id.product = 0x0001;
    usetup.id.version = 1;
    snprintf(usetup.name, sizeof(usetup.name), "BentoBar Gesture Keys");

    if (ioctl(fd, UI_DEV_SETUP, &usetup) < 0) {
        close(fd);
        return -1;
    }
    if (ioctl(fd, UI_DEV_CREATE) < 0) {
        close(fd);
        return -1;
    }

    /* Allow InputReader/EventHub time to register the new virtual keyboard before first event. */
    sleep_ms(150);
    *fd_out = fd;
    return 0;
}

int trigger_uinput_fire(int fd, int desktop_delta, gesture_type_t raw_gesture) {
    if (fd < 0) {
        return -1;
    }
    if (desktop_delta != 0) {
        uint16_t bracket = (desktop_delta > 0) ? (uint16_t)KEY_RIGHTBRACE : (uint16_t)KEY_LEFTBRACE;
        if (write_ev(fd, EV_KEY, KEY_LEFTMETA, 1) < 0 || sync_ev(fd) < 0 ||
            write_ev(fd, EV_KEY, KEY_LEFTCTRL, 1) < 0 || sync_ev(fd) < 0 ||
            write_ev(fd, EV_KEY, bracket, 1) < 0 || sync_ev(fd) < 0) {
            write_ev(fd, EV_KEY, bracket, 0);
            sync_ev(fd);
            write_ev(fd, EV_KEY, KEY_LEFTCTRL, 0);
            sync_ev(fd);
            write_ev(fd, EV_KEY, KEY_LEFTMETA, 0);
            sync_ev(fd);
            return -1;
        }
        sleep_ms(12);
        write_ev(fd, EV_KEY, bracket, 0);
        sync_ev(fd);
        write_ev(fd, EV_KEY, KEY_LEFTCTRL, 0);
        sync_ev(fd);
        write_ev(fd, EV_KEY, KEY_LEFTMETA, 0);
        sync_ev(fd);
        return 0;
    }

    if (raw_gesture == GESTURE_SWIPE_UP || raw_gesture == GESTURE_SWIPE_DOWN) {
        /* Tap KEY_LEFTMETA alone for vertical launcher/overview toggle if vertical enabled. */
        write_ev(fd, EV_KEY, KEY_LEFTMETA, 1);
        sync_ev(fd);
        sleep_ms(12);
        write_ev(fd, EV_KEY, KEY_LEFTMETA, 0);
        sync_ev(fd);
        return 0;
    }

    return 0;
}

void trigger_uinput_close(int fd) {
    if (fd < 0) {
        return;
    }
    /* Defensively ensure all four registered keys are released before destroying the device. */
    write_ev(fd, EV_KEY, KEY_RIGHTBRACE, 0);
    write_ev(fd, EV_KEY, KEY_LEFTBRACE, 0);
    write_ev(fd, EV_KEY, KEY_LEFTCTRL, 0);
    write_ev(fd, EV_KEY, KEY_LEFTMETA, 0);
    sync_ev(fd);

    ioctl(fd, UI_DEV_DESTROY);
    close(fd);
}

trigger_ctx_t *trigger_create(trigger_backend_t backend) {
    trigger_ctx_t *ctx = (trigger_ctx_t *)calloc(1, sizeof(*ctx));
    if (!ctx) {
        return NULL;
    }
    ctx->backend = backend;
    ctx->uinput_fd = -1;
    pthread_mutex_init(&ctx->lock, NULL);

    if (backend == TRIGGER_BACKEND_UINPUT) {
        if (trigger_uinput_open(&ctx->uinput_fd) < 0) {
            pthread_mutex_destroy(&ctx->lock);
            free(ctx);
            return NULL;
        }
    }
    return ctx;
}

int trigger_fire(trigger_ctx_t *ctx, gesture_type_t gesture, bool natural_direction) {
    if (!ctx) {
        return -1;
    }
    int delta = trigger_resolve_desktop_delta(gesture, natural_direction);
    pthread_mutex_lock(&ctx->lock);
    int rc = 0;
    switch (ctx->backend) {
        case TRIGGER_BACKEND_UINPUT:
            rc = trigger_uinput_fire(ctx->uinput_fd, delta, gesture);
            break;
        case TRIGGER_BACKEND_WMSHELL:
            rc = (delta != 0) ? trigger_wmshell_fire(delta) : 0;
            break;
        case TRIGGER_BACKEND_KEYCOMBO:
            rc = (delta != 0) ? trigger_keycombo_fire(delta) : 0;
            break;
        case TRIGGER_BACKEND_INJECT:
            /* Dispatched in JVM by GestureUserService via IInputManager.injectInputEvent. */
            rc = 0;
            break;
        default:
            rc = -1;
            break;
    }
    pthread_mutex_unlock(&ctx->lock);
    return rc;
}

void trigger_destroy(trigger_ctx_t *ctx) {
    if (!ctx) {
        return;
    }
    pthread_mutex_lock(&ctx->lock);
    if (ctx->uinput_fd >= 0) {
        trigger_uinput_close(ctx->uinput_fd);
        ctx->uinput_fd = -1;
    }
    pthread_mutex_unlock(&ctx->lock);
    pthread_mutex_destroy(&ctx->lock);
    free(ctx);
}
