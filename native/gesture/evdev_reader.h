#ifndef BENTOBAR_EVDEV_READER_H
#define BENTOBAR_EVDEV_READER_H

#include "gesture_types.h"
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct evdev_device_info {
    char path[300];
    char name[128];
    int32_t max_slots;
    int32_t min_x;
    int32_t max_x;
    int32_t min_y;
    int32_t max_y;
    float res_x;
    float res_y;
    int32_t score;
} evdev_device_info_t;

/* Discover candidate MT-B touchpad devices under /dev/input/event*.
   Returns number of candidates written (up to max_out), or -1 on error.
   Non-exclusive: never calls EVIOCGRAB. */
int evdev_probe_touchpads(evdev_device_info_t *out, int max_out);

/* Pick best touchpad candidate. Returns 0 if found, -1 otherwise. */
int evdev_find_best_touchpad(evdev_device_info_t *out);

/* Probe an explicit device path. Returns 0 if valid MT-B touchpad, -1 otherwise. */
int evdev_inspect_device(const char *path, evdev_device_info_t *out);

/* Open a non-blocking non-exclusive evdev fd (`O_RDONLY | O_NONBLOCK | O_CLOEXEC`). */
int evdev_open_non_exclusive(const char *path);

/* Apply hardware axis limits and resolutions to gesture_config_t if valid. */
void evdev_apply_absinfo_to_config(const evdev_device_info_t *info, gesture_config_t *cfg);

#ifdef __cplusplus
}
#endif

#endif /* BENTOBAR_EVDEV_READER_H */
