#include "gesture_engine.h"

#include <math.h>
#include <string.h>

static void reset_slots(mt_slot_state_t slots[GB_MAX_MT_SLOTS]) {
    for (int i = 0; i < GB_MAX_MT_SLOTS; ++i) {
        slots[i].tracking_id = -1;
        slots[i].x = 0;
        slots[i].y = 0;
        slots[i].pressure = 0;
        slots[i].active = false;
    }
}

static void reset_gesture_progress(gesture_engine_t *eng) {
    eng->state = GESTURE_STATE_IDLE;
    eng->candidate_since_us = 0;
    eng->drop_since_us = 0;
    eng->cooldown_since_us = 0;
    eng->dx_mm = 0.0f;
    eng->dy_mm = 0.0f;
}

static float sanitize_res(float res) {
    return (res > 0.01f && isfinite(res)) ? res : 12.0f;
}

static void sanitize_config(gesture_config_t *cfg) {
    cfg->res_x = sanitize_res(cfg->res_x);
    cfg->res_y = sanitize_res(cfg->res_y);
    if (cfg->min_swipe_mm < 2.0f || !isfinite(cfg->min_swipe_mm)) {
        cfg->min_swipe_mm = 16.0f;
    }
    if (cfg->edge_margin_mm < 0.0f || !isfinite(cfg->edge_margin_mm)) {
        cfg->edge_margin_mm = 0.0f;
    }
    if (cfg->axis_lock_ratio < 1.0f || !isfinite(cfg->axis_lock_ratio)) {
        cfg->axis_lock_ratio = 1.6f;
    }
    if (cfg->arm_stable_ms < 0) {
        cfg->arm_stable_ms = 0;
    }
    if (cfg->drop_grace_ms < 0) {
        cfg->drop_grace_ms = 0;
    }
    if (cfg->cooldown_ms < 0) {
        cfg->cooldown_ms = 0;
    }
}

void gesture_config_init_defaults(gesture_config_t *cfg) {
    if (!cfg) {
        return;
    }
    memset(cfg, 0, sizeof(*cfg));
    cfg->enabled = true;
    cfg->res_x = 12.0f;
    cfg->res_y = 12.0f;
    cfg->min_x = 0;
    cfg->max_x = 1615;
    cfg->min_y = 0;
    cfg->max_y = 1012;
    cfg->min_swipe_mm = 16.0f;
    cfg->edge_margin_mm = 6.0f;
    cfg->axis_lock_ratio = 1.6f;
    cfg->arm_stable_ms = 25;
    cfg->drop_grace_ms = 60;
    cfg->cooldown_ms = 250;
    cfg->natural_direction = true;
    cfg->vertical_enabled = false;
    cfg->cooldown_release_all = true;
    cfg->backend = TRIGGER_BACKEND_UINPUT;
}

void gesture_engine_init(gesture_engine_t *eng, const gesture_config_t *cfg) {
    if (!eng) {
        return;
    }
    memset(eng, 0, sizeof(*eng));
    if (cfg) {
        eng->cfg = *cfg;
    } else {
        gesture_config_init_defaults(&eng->cfg);
    }
    sanitize_config(&eng->cfg);
    gesture_engine_reset(eng);
}

void gesture_engine_reset(gesture_engine_t *eng) {
    if (!eng) {
        return;
    }
    eng->current_slot = 0;
    reset_slots(eng->slots);
    reset_slots(eng->prev_slots);
    eng->has_prev_frame = false;
    eng->prev_active_count = 0;
    eng->edge_blocked = false;
    eng->five_plus_blocked = false;
    reset_gesture_progress(eng);
}

void gesture_engine_update_config(gesture_engine_t *eng, const gesture_config_t *cfg) {
    if (!eng || !cfg) {
        return;
    }
    eng->cfg = *cfg;
    sanitize_config(&eng->cfg);
    if (!eng->cfg.enabled) {
        reset_gesture_progress(eng);
    }
}

static int count_active_slots(const mt_slot_state_t slots[GB_MAX_MT_SLOTS]) {
    int count = 0;
    for (int i = 0; i < GB_MAX_MT_SLOTS; ++i) {
        if (slots[i].active) {
            ++count;
        }
    }
    return count;
}

static bool same_four_contacts(
    const mt_slot_state_t prev[GB_MAX_MT_SLOTS],
    const mt_slot_state_t curr[GB_MAX_MT_SLOTS],
    int prev_count,
    int curr_count
) {
    if (prev_count != 4 || curr_count != 4) {
        return false;
    }
    for (int i = 0; i < GB_MAX_MT_SLOTS; ++i) {
        if (curr[i].active != prev[i].active) {
            return false;
        }
        if (curr[i].active && curr[i].tracking_id != prev[i].tracking_id) {
            return false;
        }
    }
    return true;
}

static bool any_contact_in_edge_margin(
    const gesture_config_t *cfg,
    const mt_slot_state_t slots[GB_MAX_MT_SLOTS]
) {
    if (cfg->edge_margin_mm <= 0.0f) {
        return false;
    }
    const bool valid_x_bounds = cfg->max_x > cfg->min_x;
    const bool valid_y_bounds = cfg->max_y > cfg->min_y;
    const float margin_x_units = cfg->edge_margin_mm * cfg->res_x;
    const float margin_y_units = cfg->edge_margin_mm * cfg->res_y;

    for (int i = 0; i < GB_MAX_MT_SLOTS; ++i) {
        if (!slots[i].active) {
            continue;
        }
        if (valid_x_bounds) {
            const float x = (float)slots[i].x;
            if (x < (float)cfg->min_x + margin_x_units ||
                x > (float)cfg->max_x - margin_x_units) {
                return true;
            }
        }
        if (valid_y_bounds) {
            const float y = (float)slots[i].y;
            if (y < (float)cfg->min_y + margin_y_units ||
                y > (float)cfg->max_y - margin_y_units) {
                return true;
            }
        }
    }
    return false;
}

static gesture_type_t detect_swipe(const gesture_config_t *cfg, float dx_mm, float dy_mm) {
    const float abs_x = fabsf(dx_mm);
    const float abs_y = fabsf(dy_mm);

    if (abs_x >= cfg->min_swipe_mm && abs_x >= cfg->axis_lock_ratio * abs_y) {
        return (dx_mm < 0.0f) ? GESTURE_SWIPE_LEFT : GESTURE_SWIPE_RIGHT;
    }
    if (cfg->vertical_enabled &&
        abs_y >= cfg->min_swipe_mm &&
        abs_y >= cfg->axis_lock_ratio * abs_x) {
        return (dy_mm < 0.0f) ? GESTURE_SWIPE_UP : GESTURE_SWIPE_DOWN;
    }
    return GESTURE_NONE;
}

static gesture_result_t process_syn_report(gesture_engine_t *eng, uint64_t ts_us) {
    gesture_result_t res;
    memset(&res, 0, sizeof(res));
    res.timestamp_us = ts_us;

    const int active_count = count_active_slots(eng->slots);
    res.active_fingers = active_count;

    if (!eng->cfg.enabled) {
        reset_gesture_progress(eng);
        eng->edge_blocked = false;
        eng->five_plus_blocked = false;
        memcpy(eng->prev_slots, eng->slots, sizeof(eng->prev_slots));
        eng->prev_active_count = active_count;
        eng->has_prev_frame = true;
        res.state = eng->state;
        return res;
    }

    if (active_count >= 5) {
        eng->five_plus_blocked = true;
        if (eng->state == GESTURE_STATE_CANDIDATE || eng->state == GESTURE_STATE_ARMED) {
            reset_gesture_progress(eng);
        }
    } else if (active_count == 0) {
        eng->five_plus_blocked = false;
        eng->edge_blocked = false;
    }

    if (active_count != 4) {
        eng->edge_blocked = false;
    }

    /* Advance single-frame TRIGGERED marker into COOLDOWN. */
    if (eng->state == GESTURE_STATE_TRIGGERED) {
        eng->state = GESTURE_STATE_COOLDOWN;
    }

    if (eng->state == GESTURE_STATE_COOLDOWN) {
        bool exit_cooldown = false;
        if (eng->cfg.cooldown_release_all) {
            exit_cooldown = (active_count == 0);
        } else {
            const uint64_t cd_us = (uint64_t)eng->cfg.cooldown_ms * 1000ULL;
            if (active_count == 0 || (ts_us >= eng->cooldown_since_us && (ts_us - eng->cooldown_since_us) >= cd_us)) {
                exit_cooldown = true;
            }
        }
        if (exit_cooldown) {
            reset_gesture_progress(eng);
        }
        memcpy(eng->prev_slots, eng->slots, sizeof(eng->prev_slots));
        eng->prev_active_count = active_count;
        eng->has_prev_frame = true;
        res.state = eng->state;
        res.dx_mm = eng->dx_mm;
        res.dy_mm = eng->dy_mm;
        return res;
    }

    const bool matching_four =
        eng->has_prev_frame &&
        same_four_contacts(eng->prev_slots, eng->slots, eng->prev_active_count, active_count);

    float frame_dx_mm = 0.0f;
    float frame_dy_mm = 0.0f;
    if (matching_four) {
        double sum_dx = 0.0;
        double sum_dy = 0.0;
        for (int i = 0; i < GB_MAX_MT_SLOTS; ++i) {
            if (eng->slots[i].active) {
                sum_dx += (double)(eng->slots[i].x - eng->prev_slots[i].x);
                sum_dy += (double)(eng->slots[i].y - eng->prev_slots[i].y);
            }
        }
        frame_dx_mm = (float)(sum_dx / (4.0 * (double)eng->cfg.res_x));
        frame_dy_mm = (float)(sum_dy / (4.0 * (double)eng->cfg.res_y));
    }

    switch (eng->state) {
        case GESTURE_STATE_IDLE:
            if (active_count == 4 && !eng->five_plus_blocked) {
                if (!eng->edge_blocked) {
                    if (any_contact_in_edge_margin(&eng->cfg, eng->slots)) {
                        /* Reject this 4-finger set until count leaves 4, preventing edge-slide leaks. */
                        eng->edge_blocked = true;
                    } else {
                        eng->dx_mm = 0.0f;
                        eng->dy_mm = 0.0f;
                        eng->candidate_since_us = ts_us;
                        eng->drop_since_us = 0;
                        if (eng->cfg.arm_stable_ms == 0) {
                            eng->state = GESTURE_STATE_ARMED;
                        } else {
                            eng->state = GESTURE_STATE_CANDIDATE;
                        }
                    }
                }
            }
            break;

        case GESTURE_STATE_CANDIDATE:
            if (active_count != 4 || eng->five_plus_blocked) {
                reset_gesture_progress(eng);
                break;
            }
            if (matching_four) {
                eng->dx_mm += frame_dx_mm;
                eng->dy_mm += frame_dy_mm;
            }
            if (ts_us >= eng->candidate_since_us) {
                const uint64_t stable_us = (uint64_t)eng->cfg.arm_stable_ms * 1000ULL;
                if ((ts_us - eng->candidate_since_us) >= stable_us) {
                    eng->state = GESTURE_STATE_ARMED;
                    eng->drop_since_us = 0;
                }
            }
            break;

        case GESTURE_STATE_ARMED:
            if (eng->five_plus_blocked || active_count > 4 || active_count <= 2) {
                reset_gesture_progress(eng);
                break;
            }
            if (active_count == 3) {
                if (eng->drop_since_us == 0) {
                    eng->drop_since_us = ts_us;
                } else if (ts_us >= eng->drop_since_us) {
                    const uint64_t grace_us = (uint64_t)eng->cfg.drop_grace_ms * 1000ULL;
                    if ((ts_us - eng->drop_since_us) > grace_us) {
                        reset_gesture_progress(eng);
                    }
                }
                break;
            }
            /* active_count == 4 */
            eng->drop_since_us = 0;
            if (matching_four) {
                eng->dx_mm += frame_dx_mm;
                eng->dy_mm += frame_dy_mm;
            }
            break;

        case GESTURE_STATE_TRIGGERED:
        case GESTURE_STATE_COOLDOWN:
            break;
    }

    if (eng->state == GESTURE_STATE_ARMED && active_count == 4) {
        const gesture_type_t detected = detect_swipe(&eng->cfg, eng->dx_mm, eng->dy_mm);
        if (detected != GESTURE_NONE) {
            eng->state = GESTURE_STATE_TRIGGERED;
            eng->cooldown_since_us = ts_us;
            eng->trigger_count++;
            res.triggered = true;
            res.gesture = detected;
        }
    }

    memcpy(eng->prev_slots, eng->slots, sizeof(eng->prev_slots));
    eng->prev_active_count = active_count;
    eng->has_prev_frame = true;

    res.state = eng->state;
    res.dx_mm = eng->dx_mm;
    res.dy_mm = eng->dy_mm;
    return res;
}

gesture_result_t gesture_engine_feed_event(
    gesture_engine_t *eng,
    uint64_t ts_us,
    uint16_t type,
    uint16_t code,
    int32_t value
) {
    gesture_result_t res;
    memset(&res, 0, sizeof(res));
    if (!eng) {
        return res;
    }
    res.state = eng->state;
    res.timestamp_us = ts_us;

    if (type == GB_EV_SYN) {
        if (code == GB_SYN_DROPPED) {
            gesture_engine_reset(eng);
            res.state = eng->state;
            return res;
        }
        if (code == GB_SYN_REPORT) {
            return process_syn_report(eng, ts_us);
        }
        return res;
    }

    if (type == GB_EV_ABS) {
        if (code == GB_ABS_MT_SLOT) {
            if (value >= 0 && value < GB_MAX_MT_SLOTS) {
                eng->current_slot = value;
            }
            return res;
        }
        if (eng->current_slot < 0 || eng->current_slot >= GB_MAX_MT_SLOTS) {
            return res;
        }
        mt_slot_state_t *slot = &eng->slots[eng->current_slot];
        switch (code) {
            case GB_ABS_MT_TRACKING_ID:
                if (value < 0) {
                    slot->tracking_id = -1;
                    slot->active = false;
                    slot->pressure = 0;
                } else {
                    slot->tracking_id = value;
                    slot->active = true; /* ABS_MT_PRESSURE == 0 never drops an active contact */
                }
                break;
            case GB_ABS_MT_POSITION_X:
                slot->x = value;
                break;
            case GB_ABS_MT_POSITION_Y:
                slot->y = value;
                break;
            case GB_ABS_MT_PRESSURE:
                slot->pressure = value;
                break;
            default:
                break;
        }
    }

    return res;
}

const char *gesture_state_name(gesture_state_t state) {
    switch (state) {
        case GESTURE_STATE_IDLE: return "IDLE";
        case GESTURE_STATE_CANDIDATE: return "CANDIDATE";
        case GESTURE_STATE_ARMED: return "ARMED";
        case GESTURE_STATE_TRIGGERED: return "TRIGGERED";
        case GESTURE_STATE_COOLDOWN: return "COOLDOWN";
        default: return "UNKNOWN";
    }
}

const char *gesture_type_name(gesture_type_t gesture) {
    switch (gesture) {
        case GESTURE_NONE: return "NONE";
        case GESTURE_SWIPE_LEFT: return "SWIPE_LEFT";
        case GESTURE_SWIPE_RIGHT: return "SWIPE_RIGHT";
        case GESTURE_SWIPE_UP: return "SWIPE_UP";
        case GESTURE_SWIPE_DOWN: return "SWIPE_DOWN";
        default: return "UNKNOWN";
    }
}
