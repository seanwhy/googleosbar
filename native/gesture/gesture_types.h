#ifndef BENTOBAR_GESTURE_TYPES_H
#define BENTOBAR_GESTURE_TYPES_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define GB_MAX_MT_SLOTS 16

/* Standard Linux input event codes (fixed ABI constants, C11 portable). */
#define GB_EV_SYN 0x00u
#define GB_EV_KEY 0x01u
#define GB_EV_ABS 0x03u

#define GB_SYN_REPORT 0x00u
#define GB_SYN_DROPPED 0x03u

#define GB_ABS_MT_SLOT 0x2fu
#define GB_ABS_MT_POSITION_X 0x35u
#define GB_ABS_MT_POSITION_Y 0x36u
#define GB_ABS_MT_TRACKING_ID 0x39u
#define GB_ABS_MT_PRESSURE 0x3au

#define GB_KEY_LEFTCTRL 29u
#define GB_KEY_LEFTBRACE 26u
#define GB_KEY_RIGHTBRACE 27u
#define GB_KEY_LEFTMETA 125u

typedef enum gesture_state {
    GESTURE_STATE_IDLE = 0,
    GESTURE_STATE_CANDIDATE = 1,
    GESTURE_STATE_ARMED = 2,
    GESTURE_STATE_TRIGGERED = 3,
    GESTURE_STATE_COOLDOWN = 4
} gesture_state_t;

typedef enum gesture_type {
    GESTURE_NONE = 0,
    GESTURE_SWIPE_LEFT = 1,
    GESTURE_SWIPE_RIGHT = 2,
    GESTURE_SWIPE_UP = 3,
    GESTURE_SWIPE_DOWN = 4
} gesture_type_t;

typedef enum trigger_backend {
    TRIGGER_BACKEND_UINPUT = 0,
    TRIGGER_BACKEND_WMSHELL = 1,
    TRIGGER_BACKEND_KEYCOMBO = 2,
    TRIGGER_BACKEND_INJECT = 3
} trigger_backend_t;

typedef struct gesture_config {
    bool enabled;
    float res_x;              /* units per mm (default 12.0) */
    float res_y;              /* units per mm (default 12.0) */
    int32_t min_x;            /* axis min (default 0) */
    int32_t max_x;            /* axis max (default 1615) */
    int32_t min_y;            /* axis min (default 0) */
    int32_t max_y;            /* axis max (default 1012) */
    float min_swipe_mm;       /* trigger distance threshold in mm (default 16.0) */
    float edge_margin_mm;     /* entry edge exclusion margin in mm (default 6.0) */
    float axis_lock_ratio;    /* primary/secondary ratio (default 1.6) */
    int32_t arm_stable_ms;    /* stable 4-finger duration before arming (default 25) */
    int32_t drop_grace_ms;    /* grace period for 1-finger micro-drop in ARMED (default 60) */
    int32_t cooldown_ms;      /* timed cooldown when !cooldown_release_all (default 250) */
    bool natural_direction;   /* swipe left -> next desk (]), swipe right -> prev desk ([) */
    bool vertical_enabled;    /* enable 4-finger up/down trigger (default false) */
    bool cooldown_release_all;/* require all fingers lifted before re-arming (default true) */
    trigger_backend_t backend;
} gesture_config_t;

typedef struct gesture_result {
    gesture_state_t state;
    gesture_type_t gesture;
    bool triggered;
    int32_t active_fingers;
    float dx_mm;
    float dy_mm;
    uint64_t timestamp_us;
} gesture_result_t;

#ifdef __cplusplus
}
#endif

#endif /* BENTOBAR_GESTURE_TYPES_H */
