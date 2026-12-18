#define _POSIX_C_SOURCE 200809L

#include "gesture_engine.h"

#include <assert.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifndef FIXTURES_DIR
#define FIXTURES_DIR "fixtures"
#endif

typedef struct parsed_replay {
    int triggers;
    gesture_type_t last_gesture;
    gesture_type_t gestures[32];
} parsed_replay_t;

static uint16_t parse_ev_type(const char *s) {
    if (strcmp(s, "EV_SYN") == 0) return GB_EV_SYN;
    if (strcmp(s, "EV_KEY") == 0) return GB_EV_KEY;
    if (strcmp(s, "EV_ABS") == 0) return GB_EV_ABS;
    return 0xffffu;
}

static uint16_t parse_ev_code(uint16_t type, const char *s) {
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

static parsed_replay_t replay_fixture(const char *filename, const gesture_config_t *cfg_override) {
    char path[1024];
    snprintf(path, sizeof(path), "%s/%s", FIXTURES_DIR, filename);
    FILE *fp = fopen(path, "r");
    if (!fp) {
        fprintf(stderr, "Failed to open fixture: %s\n", path);
        assert(fp != NULL);
    }

    gesture_engine_t eng;
    gesture_engine_init(&eng, cfg_override);

    parsed_replay_t out;
    memset(&out, 0, sizeof(out));

    char line[512];
    while (fgets(line, sizeof(line), fp) != NULL) {
        char *lb = strchr(line, '[');
        char *rb = lb ? strchr(lb, ']') : NULL;
        if (!lb || !rb) {
            continue;
        }
        unsigned long long sec = 0;
        unsigned long usec = 0;
        if (sscanf(lb + 1, "%llu.%lu", &sec, &usec) != 2) {
            continue;
        }
        uint64_t ts_us = (uint64_t)sec * 1000000ULL + (uint64_t)usec;

        char *colon = strchr(rb + 1, ':');
        if (!colon) {
            continue;
        }
        char type_str[64] = {0};
        char code_str[64] = {0};
        char val_str[64] = {0};
        if (sscanf(colon + 1, "%63s %63s %63s", type_str, code_str, val_str) != 3) {
            continue;
        }
        uint16_t ev_type = parse_ev_type(type_str);
        if (ev_type == 0xffffu) {
            continue;
        }
        uint16_t ev_code = parse_ev_code(ev_type, code_str);
        if (ev_code == 0xffffu) {
            continue;
        }
        unsigned long uval = strtoul(val_str, NULL, 16);
        int32_t ival = (int32_t)(uint32_t)uval;

        gesture_result_t r = gesture_engine_feed_event(&eng, ts_us, ev_type, ev_code, ival);
        if (r.triggered) {
            if (out.triggers < 32) {
                out.gestures[out.triggers] = r.gesture;
            }
            out.triggers++;
            out.last_gesture = r.gesture;
        }
    }

    fclose(fp);
    return out;
}

static void feed_slot_pos(
    gesture_engine_t *eng,
    uint64_t ts_us,
    int slot,
    int tracking_id,
    int32_t x,
    int32_t y,
    int32_t pressure
) {
    gesture_engine_feed_event(eng, ts_us, GB_EV_ABS, GB_ABS_MT_SLOT, slot);
    if (tracking_id >= 0) {
        gesture_engine_feed_event(eng, ts_us, GB_EV_ABS, GB_ABS_MT_TRACKING_ID, tracking_id);
    }
    gesture_engine_feed_event(eng, ts_us, GB_EV_ABS, GB_ABS_MT_POSITION_X, x);
    gesture_engine_feed_event(eng, ts_us, GB_EV_ABS, GB_ABS_MT_POSITION_Y, y);
    gesture_engine_feed_event(eng, ts_us, GB_EV_ABS, GB_ABS_MT_PRESSURE, pressure);
}

static void lift_slot(gesture_engine_t *eng, uint64_t ts_us, int slot) {
    gesture_engine_feed_event(eng, ts_us, GB_EV_ABS, GB_ABS_MT_SLOT, slot);
    gesture_engine_feed_event(eng, ts_us, GB_EV_ABS, GB_ABS_MT_TRACKING_ID, -1);
}

static gesture_result_t syn(gesture_engine_t *eng, uint64_t ts_us) {
    return gesture_engine_feed_event(eng, ts_us, GB_EV_SYN, GB_SYN_REPORT, 0);
}

static void test_fixtures(void) {
    parsed_replay_t r;

    r = replay_fixture("01_4f_left.txt", NULL);
    assert(r.triggers == 1 && r.last_gesture == GESTURE_SWIPE_LEFT);

    r = replay_fixture("01_4f_left_clean.txt", NULL);
    assert(r.triggers == 1 && r.last_gesture == GESTURE_SWIPE_LEFT);

    r = replay_fixture("02_4f_right.txt", NULL);
    assert(r.triggers == 1 && r.last_gesture == GESTURE_SWIPE_RIGHT);

    r = replay_fixture("03_4f_up.txt", NULL);
    assert(r.triggers == 0);

    r = replay_fixture("04_4f_down.txt", NULL);
    assert(r.triggers == 0);

    gesture_config_t vcfg;
    gesture_config_init_defaults(&vcfg);
    vcfg.vertical_enabled = true;
    r = replay_fixture("03_4f_up.txt", &vcfg);
    assert(r.triggers == 1 && r.last_gesture == GESTURE_SWIPE_UP);

    r = replay_fixture("04_4f_down.txt", &vcfg);
    assert(r.triggers == 1 && r.last_gesture == GESTURE_SWIPE_DOWN);

    r = replay_fixture("05_3f_left.txt", NULL);
    assert(r.triggers == 0);

    r = replay_fixture("06_3f_right.txt", NULL);
    assert(r.triggers == 0);

    r = replay_fixture("07_5f_tap.txt", NULL);
    assert(r.triggers == 0);

    r = replay_fixture("08_4f_staggered.txt", NULL);
    assert(r.triggers == 1 && r.last_gesture == GESTURE_SWIPE_LEFT);

    printf("[PASS] test_fixtures (all 9 Phase 0 fixtures)\n");
}

static void test_edge_margin(void) {
    gesture_engine_t eng;
    gesture_engine_init(&eng, NULL);

    /* Case 1: Start inside left edge (< 72 units = 6mm) and swipe RIGHT +30mm (+360 units).
       Must NEVER trigger even after fingers enter interior zone. */
    uint64_t t = 1000000ULL;
    for (int i = 0; i < 4; ++i) {
        feed_slot_pos(&eng, t, i, 10 + i, 30 + i * 100, 500, 0);
    }
    gesture_result_t r = syn(&eng, t);
    assert(r.state == GESTURE_STATE_IDLE);

    int triggers = 0;
    for (int step = 1; step <= 12; ++step) {
        t += 8000ULL;
        for (int i = 0; i < 4; ++i) {
            feed_slot_pos(&eng, t, i, -1, 30 + i * 100 + step * 35, 500, 30);
        }
        r = syn(&eng, t);
        if (r.triggered) triggers++;
    }
    assert(triggers == 0);
    assert(r.state == GESTURE_STATE_IDLE);

    /* Lift all, start cleanly inside safe zone (x = 260, > 72), then swipe LEFT into edge (x = 10).
       Edge margin is entry-only, so once ARMED it MUST trigger SWIPE_LEFT! */
    t += 10000ULL;
    for (int i = 0; i < 4; ++i) lift_slot(&eng, t, i);
    syn(&eng, t);

    t += 20000ULL;
    for (int i = 0; i < 4; ++i) {
        feed_slot_pos(&eng, t, i, 20 + i, 260 + i * 120, 500, 0);
    }
    r = syn(&eng, t);
    assert(r.state == GESTURE_STATE_CANDIDATE);

    for (int step = 1; step <= 10; ++step) {
        t += 8000ULL;
        for (int i = 0; i < 4; ++i) {
            int32_t nx = 260 + i * 120 - step * 25;
            if (nx < 5) nx = 5;
            feed_slot_pos(&eng, t, i, -1, nx, 500, 35);
        }
        r = syn(&eng, t);
        if (r.triggered) triggers++;
    }
    assert(triggers == 1);

    printf("[PASS] test_edge_margin\n");
}

static void test_sub_threshold_and_axis_lock(void) {
    gesture_engine_t eng;
    gesture_engine_init(&eng, NULL);

    /* Case 1: Sub-threshold jitter (-10mm = -120 units < 16mm = 192 units). */
    uint64_t t = 1000000ULL;
    for (int i = 0; i < 4; ++i) {
        feed_slot_pos(&eng, t, i, 1 + i, 800 + i * 100, 500, 0);
    }
    syn(&eng, t);
    int triggers = 0;
    for (int step = 1; step <= 8; ++step) {
        t += 8000ULL;
        for (int i = 0; i < 4; ++i) {
            feed_slot_pos(&eng, t, i, -1, 800 + i * 100 - step * 15, 500, 20);
        }
        if (syn(&eng, t).triggered) triggers++;
    }
    assert(triggers == 0);

    /* Lift */
    t += 10000ULL;
    for (int i = 0; i < 4; ++i) lift_slot(&eng, t, i);
    syn(&eng, t);

    /* Case 2: Diagonal move dx=-20mm (-240u), dy=+15mm (+180u) -> ratio 1.33 < 1.6 -> NO trigger. */
    t += 20000ULL;
    for (int i = 0; i < 4; ++i) {
        feed_slot_pos(&eng, t, i, 10 + i, 900 + i * 100, 300, 0);
    }
    syn(&eng, t);
    for (int step = 1; step <= 10; ++step) {
        t += 8000ULL;
        for (int i = 0; i < 4; ++i) {
            feed_slot_pos(&eng, t, i, -1, 900 + i * 100 - step * 24, 300 + step * 18, 25);
        }
        if (syn(&eng, t).triggered) triggers++;
    }
    assert(triggers == 0);

    printf("[PASS] test_sub_threshold_and_axis_lock\n");
}

static void test_drop_grace_and_syn_dropped(void) {
    gesture_engine_t eng;
    gesture_engine_init(&eng, NULL);

    /* 1. Arm cleanly, drop finger 3 for 40ms (<= 60ms grace), recover and finish swipe -> MUST trigger. */
    uint64_t t = 1000000ULL;
    for (int i = 0; i < 4; ++i) feed_slot_pos(&eng, t, i, 1 + i, 900 + i * 100, 500, 0);
    syn(&eng, t);

    t += 30000ULL; /* 30ms -> ARMED */
    for (int i = 0; i < 4; ++i) feed_slot_pos(&eng, t, i, -1, 860 + i * 100, 500, 30);
    gesture_result_t r = syn(&eng, t);
    assert(r.state == GESTURE_STATE_ARMED);

    /* Drop finger 3 for 40ms */
    t += 8000ULL;
    lift_slot(&eng, t, 3);
    r = syn(&eng, t);
    assert(r.state == GESTURE_STATE_ARMED);

    t += 40000ULL;
    for (int i = 0; i < 3; ++i) feed_slot_pos(&eng, t, i, -1, 840 + i * 100, 500, 30);
    r = syn(&eng, t);
    assert(r.state == GESTURE_STATE_ARMED);

    /* 4th finger comes back with a new tracking ID (no centroid jump!) */
    t += 8000ULL;
    feed_slot_pos(&eng, t, 3, 99, 1140, 500, 0);
    r = syn(&eng, t);
    assert(r.state == GESTURE_STATE_ARMED);

    int triggers = 0;
    for (int step = 1; step <= 10; ++step) {
        t += 8000ULL;
        for (int i = 0; i < 4; ++i) {
            int32_t base = (i < 3) ? (840 + i * 100) : 1140;
            feed_slot_pos(&eng, t, i, -1, base - step * 30, 500, 30);
        }
        r = syn(&eng, t);
        if (r.triggered) {
            triggers++;
            assert(r.gesture == GESTURE_SWIPE_LEFT);
        }
    }
    assert(triggers == 1);

    /* 2. Cooldown check: fingers remain down and move further left -> MUST NOT re-trigger. */
    for (int step = 11; step <= 16; ++step) {
        t += 8000ULL;
        for (int i = 0; i < 4; ++i) {
            int32_t base = (i < 3) ? (840 + i * 100) : 1140;
            feed_slot_pos(&eng, t, i, -1, base - step * 30, 500, 30);
        }
        r = syn(&eng, t);
        assert(!r.triggered);
        assert(r.state == GESTURE_STATE_COOLDOWN);
    }

    /* Lift all -> returns to IDLE */
    t += 8000ULL;
    for (int i = 0; i < 4; ++i) lift_slot(&eng, t, i);
    r = syn(&eng, t);
    assert(r.state == GESTURE_STATE_IDLE);

    /* 3. SYN_DROPPED resets ARMED mid-swipe cleanly. */
    t += 20000ULL;
    for (int i = 0; i < 4; ++i) feed_slot_pos(&eng, t, i, 200 + i, 900 + i * 100, 500, 0);
    syn(&eng, t);
    t += 30000ULL;
    for (int i = 0; i < 4; ++i) feed_slot_pos(&eng, t, i, -1, 760 + i * 100, 500, 30); /* -11.6mm */
    r = syn(&eng, t);
    assert(r.state == GESTURE_STATE_ARMED);

    t += 5000ULL;
    r = gesture_engine_feed_event(&eng, t, GB_EV_SYN, GB_SYN_DROPPED, 0);
    assert(r.state == GESTURE_STATE_IDLE);
    assert(fabsf(eng.dx_mm) < 0.001f && fabsf(eng.dy_mm) < 0.001f);

    /* 4. Drop grace expired (> 60ms) returns to IDLE. */
    t += 20000ULL;
    for (int i = 0; i < 4; ++i) feed_slot_pos(&eng, t, i, 300 + i, 900 + i * 100, 500, 0);
    syn(&eng, t);
    t += 30000ULL;
    for (int i = 0; i < 4; ++i) feed_slot_pos(&eng, t, i, -1, 880 + i * 100, 500, 30);
    assert(syn(&eng, t).state == GESTURE_STATE_ARMED);

    t += 8000ULL;
    lift_slot(&eng, t, 3);
    assert(syn(&eng, t).state == GESTURE_STATE_ARMED);

    t += 75000ULL; /* > 60ms grace */
    assert(syn(&eng, t).state == GESTURE_STATE_IDLE);

    printf("[PASS] test_drop_grace_and_syn_dropped\n");
}

int main(void) {
    test_fixtures();
    test_edge_margin();
    test_sub_threshold_and_axis_lock();
    test_drop_grace_and_syn_dropped();
    printf("All gesture engine tests passed.\n");
    return 0;
}
