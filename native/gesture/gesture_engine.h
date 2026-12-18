#ifndef BENTOBAR_GESTURE_ENGINE_H
#define BENTOBAR_GESTURE_ENGINE_H

#include "gesture_types.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct mt_slot_state {
    int32_t tracking_id; /* -1 when inactive */
    int32_t x;
    int32_t y;
    int32_t pressure;
    bool active;
} mt_slot_state_t;

typedef struct gesture_engine {
    gesture_config_t cfg;
    gesture_state_t state;

    int32_t current_slot;
    mt_slot_state_t slots[GB_MAX_MT_SLOTS];
    mt_slot_state_t prev_slots[GB_MAX_MT_SLOTS];
    bool has_prev_frame;
    int32_t prev_active_count;

    bool edge_blocked;        /* latched if a 4-finger contact group started in the edge zone */
    bool five_plus_blocked;   /* latched if >= 5 contacts were touched until active count drops */

    uint64_t candidate_since_us;
    uint64_t drop_since_us;
    uint64_t cooldown_since_us;

    float dx_mm;
    float dy_mm;

    uint64_t trigger_count;
} gesture_engine_t;

void gesture_config_init_defaults(gesture_config_t *cfg);
void gesture_engine_init(gesture_engine_t *eng, const gesture_config_t *cfg);
void gesture_engine_reset(gesture_engine_t *eng);
void gesture_engine_update_config(gesture_engine_t *eng, const gesture_config_t *cfg);

gesture_result_t gesture_engine_feed_event(
    gesture_engine_t *eng,
    uint64_t ts_us,
    uint16_t type,
    uint16_t code,
    int32_t value
);

const char *gesture_state_name(gesture_state_t state);
const char *gesture_type_name(gesture_type_t gesture);

#ifdef __cplusplus
}
#endif

#endif /* BENTOBAR_GESTURE_ENGINE_H */
