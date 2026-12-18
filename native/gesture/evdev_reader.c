#define _POSIX_C_SOURCE 200809L

#include "evdev_reader.h"

#include <dirent.h>
#include <fcntl.h>
#include <linux/input.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

#ifndef INPUT_PROP_POINTER
#define INPUT_PROP_POINTER 0x00
#endif
#ifndef INPUT_PROP_DIRECT
#define INPUT_PROP_DIRECT 0x01
#endif
#ifndef INPUT_PROP_BUTTONPAD
#define INPUT_PROP_BUTTONPAD 0x02
#endif

#define BITS_PER_LONG (sizeof(unsigned long) * 8)
#define NBITS(x) ((((x) - 1) / BITS_PER_LONG) + 1)
#define TEST_BIT(bit, arr) (((arr)[(bit) / BITS_PER_LONG] >> ((bit) % BITS_PER_LONG)) & 1UL)

static void sanitize_name(char *s) {
    for (size_t i = 0; s[i] != '\0'; ++i) {
        if (s[i] == '"' || s[i] == '\\' || s[i] < 0x20) {
            s[i] = ' ';
        }
    }
}

int evdev_inspect_device(const char *path, evdev_device_info_t *out) {
    if (!path || !out) {
        return -1;
    }
    int fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) {
        return -1;
    }

    unsigned long evbits[NBITS(EV_MAX + 1)] = {0};
    unsigned long absbits[NBITS(ABS_MAX + 1)] = {0};
    unsigned long keybits[NBITS(KEY_MAX + 1)] = {0};
    unsigned long propbits[NBITS(INPUT_PROP_MAX + 1)] = {0};

    if (ioctl(fd, EVIOCGBIT(0, sizeof(evbits)), evbits) < 0) {
        close(fd);
        return -1;
    }
    if (!TEST_BIT(EV_ABS, evbits) || !TEST_BIT(EV_KEY, evbits)) {
        close(fd);
        return -1;
    }
    if (ioctl(fd, EVIOCGBIT(EV_ABS, sizeof(absbits)), absbits) < 0) {
        close(fd);
        return -1;
    }
    if (!TEST_BIT(ABS_MT_SLOT, absbits) ||
        !TEST_BIT(ABS_MT_TRACKING_ID, absbits) ||
        !TEST_BIT(ABS_MT_POSITION_X, absbits) ||
        !TEST_BIT(ABS_MT_POSITION_Y, absbits)) {
        close(fd);
        return -1;
    }

    memset(keybits, 0, sizeof(keybits));
    ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(keybits)), keybits);
    memset(propbits, 0, sizeof(propbits));
    ioctl(fd, EVIOCGPROP(sizeof(propbits)), propbits);

    /* Reject direct touchscreens cleanly unless nothing else exists; still exclude INPUT_PROP_DIRECT. */
    if (TEST_BIT(INPUT_PROP_DIRECT, propbits)) {
        close(fd);
        return -1;
    }

    int32_t score = 0;
    if (TEST_BIT(INPUT_PROP_POINTER, propbits)) score += 40;
    if (TEST_BIT(INPUT_PROP_BUTTONPAD, propbits)) score += 20;
    if (TEST_BIT(BTN_TOOL_QUADTAP, keybits)) score += 20;
    if (TEST_BIT(BTN_TOOL_FINGER, keybits)) score += 10;
    if (TEST_BIT(BTN_LEFT, keybits) || TEST_BIT(BTN_MOUSE, keybits)) score += 10;
    if (score == 0) {
        /* Requires at least touchpad-like key capability. */
        if (!TEST_BIT(BTN_TOUCH, keybits)) {
            close(fd);
            return -1;
        }
        score = 5;
    }

    memset(out, 0, sizeof(*out));
    snprintf(out->path, sizeof(out->path), "%s", path);
    if (ioctl(fd, EVIOCGNAME(sizeof(out->name) - 1), out->name) < 0) {
        snprintf(out->name, sizeof(out->name), "Touchpad");
    }
    sanitize_name(out->name);

    struct input_absinfo abs_x;
    struct input_absinfo abs_y;
    struct input_absinfo abs_slot;
    memset(&abs_x, 0, sizeof(abs_x));
    memset(&abs_y, 0, sizeof(abs_y));
    memset(&abs_slot, 0, sizeof(abs_slot));

    if (ioctl(fd, EVIOCGABS(ABS_MT_POSITION_X), &abs_x) == 0) {
        out->min_x = abs_x.minimum;
        out->max_x = abs_x.maximum;
        out->res_x = (abs_x.resolution > 0) ? (float)abs_x.resolution : 12.0f;
    } else {
        out->max_x = 1615;
        out->res_x = 12.0f;
    }

    if (ioctl(fd, EVIOCGABS(ABS_MT_POSITION_Y), &abs_y) == 0) {
        out->min_y = abs_y.minimum;
        out->max_y = abs_y.maximum;
        out->res_y = (abs_y.resolution > 0) ? (float)abs_y.resolution : 12.0f;
    } else {
        out->max_y = 1012;
        out->res_y = 12.0f;
    }

    if (ioctl(fd, EVIOCGABS(ABS_MT_SLOT), &abs_slot) == 0 && abs_slot.maximum >= 0) {
        out->max_slots = abs_slot.maximum + 1;
    } else {
        out->max_slots = 5;
    }
    out->score = score;

    close(fd);
    return 0;
}

static int compare_candidates_desc(const void *a, const void *b) {
    const evdev_device_info_t *da = (const evdev_device_info_t *)a;
    const evdev_device_info_t *db = (const evdev_device_info_t *)b;
    if (db->score != da->score) {
        return (db->score > da->score) ? 1 : -1;
    }
    return strcmp(da->path, db->path);
}

int evdev_probe_touchpads(evdev_device_info_t *out, int max_out) {
    if (!out || max_out <= 0) {
        return -1;
    }
    DIR *dir = opendir("/dev/input");
    if (!dir) {
        return 0;
    }
    int count = 0;
    struct dirent *ent;
    while ((ent = readdir(dir)) != NULL && count < max_out) {
        if (strncmp(ent->d_name, "event", 5) != 0) {
            continue;
        }
        char path[300];
        snprintf(path, sizeof(path), "/dev/input/%s", ent->d_name);
        evdev_device_info_t info;
        if (evdev_inspect_device(path, &info) == 0) {
            out[count++] = info;
        }
    }
    closedir(dir);
    if (count > 1) {
        qsort(out, (size_t)count, sizeof(evdev_device_info_t), compare_candidates_desc);
    }
    return count;
}

int evdev_find_best_touchpad(evdev_device_info_t *out) {
    if (!out) {
        return -1;
    }
    evdev_device_info_t list[16];
    int n = evdev_probe_touchpads(list, 16);
    if (n <= 0) {
        return -1;
    }
    *out = list[0];
    return 0;
}

int evdev_open_non_exclusive(const char *path) {
    if (!path) {
        return -1;
    }
    /* Strictly non-exclusive: never EVIOCGRAB. */
    return open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
}

void evdev_apply_absinfo_to_config(const evdev_device_info_t *info, gesture_config_t *cfg) {
    if (!info || !cfg) {
        return;
    }
    if (info->max_x > info->min_x) {
        cfg->min_x = info->min_x;
        cfg->max_x = info->max_x;
    }
    if (info->max_y > info->min_y) {
        cfg->min_y = info->min_y;
        cfg->max_y = info->max_y;
    }
    if (info->res_x > 0.1f) {
        cfg->res_x = info->res_x;
    }
    if (info->res_y > 0.1f) {
        cfg->res_y = info->res_y;
    }
}
