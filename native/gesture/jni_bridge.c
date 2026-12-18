#define _POSIX_C_SOURCE 200809L

#include "evdev_reader.h"
#include "gesture_engine.h"
#include "trigger.h"

#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <linux/input.h>
#include <poll.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#ifdef __ANDROID__
#include <android/log.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "BentoGesture", __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "BentoGesture", __VA_ARGS__)
#else
#define LOGI(...) ((void)0)
#define LOGW(...) ((void)0)
#endif

#define GB_NATIVE_VERSION "2.5.4-native-1"

typedef struct daemon_ctx {
    JavaVM *jvm;
    jobject callback_ref;
    jmethodID mid_on_gesture;
    jmethodID mid_on_status;

    pthread_mutex_t lock;
    pthread_t thread;
    bool thread_started;
    bool stop_requested;
    bool running;
    bool paused;
    bool config_dirty;

    int wake_pipe[2];
    char requested_device[256];
    char active_device[256];
    char active_name[128];
    char last_error[128];

    gesture_config_t cfg;
    trigger_backend_t active_backend;
    trigger_ctx_t *trig;
    uint64_t trigger_count;
} daemon_ctx_t;

static void wake_worker(daemon_ctx_t *ctx) {
    if (ctx && ctx->wake_pipe[1] >= 0) {
        char b = 1;
        ssize_t ignored = write(ctx->wake_pipe[1], &b, 1);
        (void)ignored;
    }
}

static void drain_wake(int fd) {
    char buf[32];
    while (read(fd, buf, sizeof(buf)) > 0) {
    }
}

static void notify_status_jni(
    JNIEnv *env,
    daemon_ctx_t *ctx,
    bool running,
    const char *dev_path,
    const char *dev_name,
    const char *error
) {
    if (!env || !ctx || !ctx->callback_ref || !ctx->mid_on_status) {
        return;
    }
    jstring jpath = (*env)->NewStringUTF(env, dev_path ? dev_path : "");
    jstring jname = (*env)->NewStringUTF(env, dev_name ? dev_name : "");
    jstring jerr = (*env)->NewStringUTF(env, error ? error : "");
    (*env)->CallVoidMethod(
        env, ctx->callback_ref, ctx->mid_on_status,
        running ? JNI_TRUE : JNI_FALSE, jpath, jname, jerr);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
    }
    (*env)->DeleteLocalRef(env, jpath);
    (*env)->DeleteLocalRef(env, jname);
    (*env)->DeleteLocalRef(env, jerr);
}

static void notify_gesture_jni(
    JNIEnv *env,
    daemon_ctx_t *ctx,
    const gesture_result_t *res
) {
    if (!env || !ctx || !ctx->callback_ref || !ctx->mid_on_gesture) {
        return;
    }
    (*env)->CallVoidMethod(
        env, ctx->callback_ref, ctx->mid_on_gesture,
        (jint)res->gesture,
        (jint)res->active_fingers,
        (jfloat)res->dx_mm,
        (jfloat)res->dy_mm,
        (jlong)res->timestamp_us);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
    }
}

static void *daemon_thread_fn(void *arg) {
    daemon_ctx_t *ctx = (daemon_ctx_t *)arg;
    JNIEnv *env = NULL;
    bool attached = false;
    if (ctx->jvm && (*ctx->jvm)->AttachCurrentThread(ctx->jvm, &env, NULL) == JNI_OK) {
        attached = true;
    }

    evdev_device_info_t dev_info;
    memset(&dev_info, 0, sizeof(dev_info));

    pthread_mutex_lock(&ctx->lock);
    char req_dev[256];
    snprintf(req_dev, sizeof(req_dev), "%s", ctx->requested_device);
    gesture_config_t local_cfg = ctx->cfg;
    bool local_paused = ctx->paused;
    pthread_mutex_unlock(&ctx->lock);

    int find_rc = (req_dev[0] != '\0')
        ? evdev_inspect_device(req_dev, &dev_info)
        : evdev_find_best_touchpad(&dev_info);

    if (find_rc != 0) {
        pthread_mutex_lock(&ctx->lock);
        snprintf(ctx->last_error, sizeof(ctx->last_error), "touchpad_not_found");
        ctx->running = false;
        pthread_mutex_unlock(&ctx->lock);
        notify_status_jni(env, ctx, false, "", "", "touchpad_not_found");
        if (attached) (*ctx->jvm)->DetachCurrentThread(ctx->jvm);
        return NULL;
    }

    evdev_apply_absinfo_to_config(&dev_info, &local_cfg);

    int evfd = evdev_open_non_exclusive(dev_info.path);
    if (evfd < 0) {
        char err_copy[128];
        pthread_mutex_lock(&ctx->lock);
        snprintf(ctx->last_error, sizeof(ctx->last_error), "evdev_open_failed:%d", errno);
        snprintf(err_copy, sizeof(err_copy), "%s", ctx->last_error);
        ctx->running = false;
        pthread_mutex_unlock(&ctx->lock);
        notify_status_jni(env, ctx, false, dev_info.path, dev_info.name, err_copy);
        if (attached) (*ctx->jvm)->DetachCurrentThread(ctx->jvm);
        return NULL;
    }

    trigger_ctx_t *trig = trigger_create(local_cfg.backend);
    if (!trig) {
        char err_copy[128];
        close(evfd);
        pthread_mutex_lock(&ctx->lock);
        snprintf(ctx->last_error, sizeof(ctx->last_error),
            local_cfg.backend == TRIGGER_BACKEND_UINPUT ? "uinput_open_failed:%d" : "trigger_init_failed",
            errno);
        snprintf(err_copy, sizeof(err_copy), "%s", ctx->last_error);
        ctx->running = false;
        pthread_mutex_unlock(&ctx->lock);
        notify_status_jni(env, ctx, false, dev_info.path, dev_info.name, err_copy);
        if (attached) (*ctx->jvm)->DetachCurrentThread(ctx->jvm);
        return NULL;
    }

    gesture_engine_t eng;
    gesture_engine_init(&eng, &local_cfg);

    pthread_mutex_lock(&ctx->lock);
    snprintf(ctx->active_device, sizeof(ctx->active_device), "%s", dev_info.path);
    snprintf(ctx->active_name, sizeof(ctx->active_name), "%s", dev_info.name);
    ctx->active_backend = local_cfg.backend;
    ctx->trig = trig;
    ctx->running = true;
    ctx->last_error[0] = '\0';
    pthread_mutex_unlock(&ctx->lock);

    notify_status_jni(env, ctx, true, dev_info.path, dev_info.name, "");
    LOGI("Gesture daemon started on %s (%s)", dev_info.path, dev_info.name);

    struct pollfd pfds[2];
    pfds[0].fd = evfd;
    pfds[0].events = POLLIN;
    pfds[1].fd = ctx->wake_pipe[0];
    pfds[1].events = POLLIN;

    for (;;) {
        int rc = poll(pfds, 2, -1);
        if (rc < 0) {
            if (errno == EINTR) continue;
            pthread_mutex_lock(&ctx->lock);
            snprintf(ctx->last_error, sizeof(ctx->last_error), "poll_error:%d", errno);
            pthread_mutex_unlock(&ctx->lock);
            break;
        }

        if (pfds[1].revents & POLLIN) {
            drain_wake(ctx->wake_pipe[0]);
            pthread_mutex_lock(&ctx->lock);
            bool stop = ctx->stop_requested;
            bool dirty = ctx->config_dirty;
            local_paused = ctx->paused;
            if (dirty) {
                gesture_config_t updated = ctx->cfg;
                updated.min_x = local_cfg.min_x;
                updated.max_x = local_cfg.max_x;
                updated.min_y = local_cfg.min_y;
                updated.max_y = local_cfg.max_y;
                updated.res_x = local_cfg.res_x;
                updated.res_y = local_cfg.res_y;
                bool backend_changed = (updated.backend != ctx->active_backend);
                local_cfg = updated;
                ctx->config_dirty = false;
                if (backend_changed) {
                    trigger_ctx_t *next_trig = trigger_create(local_cfg.backend);
                    if (next_trig) {
                        trigger_destroy(ctx->trig);
                        ctx->trig = next_trig;
                        trig = next_trig;
                        ctx->active_backend = local_cfg.backend;
                        ctx->last_error[0] = '\0';
                    } else {
                        snprintf(ctx->last_error, sizeof(ctx->last_error), "backend_switch_failed");
                    }
                }
                gesture_engine_update_config(&eng, &local_cfg);
            }
            pthread_mutex_unlock(&ctx->lock);
            if (local_paused) {
                gesture_engine_reset(&eng);
            }
            if (stop) break;
        }

        if (pfds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) {
            pthread_mutex_lock(&ctx->lock);
            snprintf(ctx->last_error, sizeof(ctx->last_error), "device_disconnected");
            pthread_mutex_unlock(&ctx->lock);
            break;
        }

        if (pfds[0].revents & POLLIN) {
            struct input_event evs[64];
            for (;;) {
                ssize_t n = read(evfd, evs, sizeof(evs));
                if (n < 0) {
                    if (errno == EAGAIN || errno == EWOULDBLOCK) break;
                    if (errno == EINTR) continue;
                    pthread_mutex_lock(&ctx->lock);
                    snprintf(ctx->last_error, sizeof(ctx->last_error), "read_error:%d", errno);
                    pthread_mutex_unlock(&ctx->lock);
                    goto done;
                }
                if (n == 0) {
                    goto done;
                }
                if (local_paused) {
                    continue;
                }
                size_t count = (size_t)n / sizeof(struct input_event);
                for (size_t i = 0; i < count; ++i) {
                    uint64_t ts_us = (uint64_t)evs[i].input_event_sec * 1000000ULL +
                                     (uint64_t)evs[i].input_event_usec;
                    gesture_result_t r = gesture_engine_feed_event(
                        &eng, ts_us, evs[i].type, evs[i].code, evs[i].value);
                    if (r.triggered) {
                        pthread_mutex_lock(&ctx->lock);
                        trigger_ctx_t *active_trig = ctx->trig;
                        bool nat = local_cfg.natural_direction;
                        ctx->trigger_count++;
                        pthread_mutex_unlock(&ctx->lock);

                        if (active_trig && local_cfg.backend != TRIGGER_BACKEND_INJECT) {
                            trigger_fire(active_trig, r.gesture, nat);
                        }
                        notify_gesture_jni(env, ctx, &r);
                    }
                }
            }
        }
    }

done:
    close(evfd);
    pthread_mutex_lock(&ctx->lock);
    trigger_ctx_t *to_free = ctx->trig;
    ctx->trig = NULL;
    ctx->running = false;
    char err_copy[128];
    snprintf(err_copy, sizeof(err_copy), "%s", ctx->last_error);
    pthread_mutex_unlock(&ctx->lock);

    if (to_free) {
        trigger_destroy(to_free);
    }
    notify_status_jni(env, ctx, false, dev_info.path, dev_info.name, err_copy);
    if (attached) {
        (*ctx->jvm)->DetachCurrentThread(ctx->jvm);
    }
    LOGI("Gesture daemon stopped");
    return NULL;
}

JNIEXPORT jstring JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeVersion(JNIEnv *env, jclass clazz) {
    (void)clazz;
    return (*env)->NewStringUTF(env, GB_NATIVE_VERSION);
}

JNIEXPORT jstring JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeProbeDevices(JNIEnv *env, jclass clazz) {
    (void)clazz;
    evdev_device_info_t devs[16];
    int n = evdev_probe_touchpads(devs, 16);
    if (n <= 0) {
        return (*env)->NewStringUTF(env, "[]");
    }

    char buf[4096];
    size_t pos = 0;
    pos += (size_t)snprintf(buf + pos, sizeof(buf) - pos, "[");
    for (int i = 0; i < n && pos + 256 < sizeof(buf); ++i) {
        pos += (size_t)snprintf(buf + pos, sizeof(buf) - pos,
            "%s{\"path\":\"%s\",\"name\":\"%s\",\"slots\":%d,\"maxX\":%d,\"maxY\":%d,\"resX\":%.1f,\"resY\":%.1f,\"score\":%d}",
            (i > 0) ? "," : "",
            devs[i].path, devs[i].name, devs[i].max_slots,
            devs[i].max_x, devs[i].max_y, devs[i].res_x, devs[i].res_y, devs[i].score);
    }
    snprintf(buf + pos, sizeof(buf) - pos, "]");
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT jlong JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeCreateEngine(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    gesture_engine_t *eng = (gesture_engine_t *)calloc(1, sizeof(gesture_engine_t));
    if (!eng) {
        return 0L;
    }
    gesture_engine_init(eng, NULL);
    return (jlong)(uintptr_t)eng;
}

JNIEXPORT void JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeDestroyEngine(JNIEnv *env, jclass clazz, jlong handle) {
    (void)env;
    (void)clazz;
    gesture_engine_t *eng = (gesture_engine_t *)(uintptr_t)handle;
    free(eng);
}

JNIEXPORT void JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeConfigureEngine(
    JNIEnv *env, jclass clazz, jlong handle,
    jboolean enabled, jfloat minSwipeMm, jfloat edgeMarginMm, jfloat axisLockRatio,
    jint armStableMs, jint dropGraceMs, jboolean naturalDir, jboolean verticalEnabled,
    jboolean cooldownReleaseAll, jint backend
) {
    (void)env;
    (void)clazz;
    gesture_engine_t *eng = (gesture_engine_t *)(uintptr_t)handle;
    if (!eng) return;
    gesture_config_t cfg = eng->cfg;
    cfg.enabled = (enabled == JNI_TRUE);
    cfg.min_swipe_mm = (float)minSwipeMm;
    cfg.edge_margin_mm = (float)edgeMarginMm;
    cfg.axis_lock_ratio = (float)axisLockRatio;
    cfg.arm_stable_ms = (int32_t)armStableMs;
    cfg.drop_grace_ms = (int32_t)dropGraceMs;
    cfg.natural_direction = (naturalDir == JNI_TRUE);
    cfg.vertical_enabled = (verticalEnabled == JNI_TRUE);
    cfg.cooldown_release_all = (cooldownReleaseAll == JNI_TRUE);
    cfg.backend = (trigger_backend_t)backend;
    gesture_engine_update_config(eng, &cfg);
}

JNIEXPORT jintArray JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeFeedEvent(
    JNIEnv *env, jclass clazz, jlong handle,
    jlong tsUs, jint type, jint code, jint value
) {
    (void)clazz;
    gesture_engine_t *eng = (gesture_engine_t *)(uintptr_t)handle;
    jint buf[4] = {0, 0, 0, 0};
    if (eng) {
        gesture_result_t r = gesture_engine_feed_event(
            eng, (uint64_t)tsUs, (uint16_t)type, (uint16_t)code, (int32_t)value);
        buf[0] = (jint)r.state;
        buf[1] = (jint)r.gesture;
        buf[2] = r.triggered ? 1 : 0;
        buf[3] = (jint)r.active_fingers;
    }
    jintArray out = (*env)->NewIntArray(env, 4);
    if (out) {
        (*env)->SetIntArrayRegion(env, out, 0, 4, buf);
    }
    return out;
}

JNIEXPORT jlong JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeStartDaemon(
    JNIEnv *env, jclass clazz,
    jstring devicePath,
    jboolean enabled, jfloat minSwipeMm, jfloat edgeMarginMm, jfloat axisLockRatio,
    jint armStableMs, jint dropGraceMs, jboolean naturalDir, jboolean verticalEnabled,
    jboolean cooldownReleaseAll, jint backend, jobject callback
) {
    (void)clazz;
    daemon_ctx_t *ctx = (daemon_ctx_t *)calloc(1, sizeof(daemon_ctx_t));
    if (!ctx) return 0L;

    pthread_mutex_init(&ctx->lock, NULL);
    ctx->wake_pipe[0] = -1;
    ctx->wake_pipe[1] = -1;
    if (pipe(ctx->wake_pipe) != 0) {
        pthread_mutex_destroy(&ctx->lock);
        free(ctx);
        return 0L;
    }
    fcntl(ctx->wake_pipe[0], F_SETFL, O_NONBLOCK | O_CLOEXEC);
    fcntl(ctx->wake_pipe[1], F_SETFL, O_NONBLOCK | O_CLOEXEC);

    (*env)->GetJavaVM(env, &ctx->jvm);
    if (callback) {
        ctx->callback_ref = (*env)->NewGlobalRef(env, callback);
        jclass cb_cls = (*env)->GetObjectClass(env, callback);
        ctx->mid_on_gesture = (*env)->GetMethodID(env, cb_cls, "onGesture", "(IIFFJ)V");
        ctx->mid_on_status = (*env)->GetMethodID(
            env, cb_cls, "onStatusChanged",
            "(ZLjava/lang/String;Ljava/lang/String;Ljava/lang/String;)V");
        (*env)->DeleteLocalRef(env, cb_cls);
    }

    if (devicePath) {
        const char *utf = (*env)->GetStringUTFChars(env, devicePath, NULL);
        if (utf) {
            snprintf(ctx->requested_device, sizeof(ctx->requested_device), "%s", utf);
            (*env)->ReleaseStringUTFChars(env, devicePath, utf);
        }
    }

    gesture_config_init_defaults(&ctx->cfg);
    ctx->cfg.enabled = (enabled == JNI_TRUE);
    ctx->cfg.min_swipe_mm = (float)minSwipeMm;
    ctx->cfg.edge_margin_mm = (float)edgeMarginMm;
    ctx->cfg.axis_lock_ratio = (float)axisLockRatio;
    ctx->cfg.arm_stable_ms = (int32_t)armStableMs;
    ctx->cfg.drop_grace_ms = (int32_t)dropGraceMs;
    ctx->cfg.natural_direction = (naturalDir == JNI_TRUE);
    ctx->cfg.vertical_enabled = (verticalEnabled == JNI_TRUE);
    ctx->cfg.cooldown_release_all = (cooldownReleaseAll == JNI_TRUE);
    ctx->cfg.backend = (trigger_backend_t)backend;

    if (pthread_create(&ctx->thread, NULL, daemon_thread_fn, ctx) != 0) {
        if (ctx->callback_ref) (*env)->DeleteGlobalRef(env, ctx->callback_ref);
        close(ctx->wake_pipe[0]);
        close(ctx->wake_pipe[1]);
        pthread_mutex_destroy(&ctx->lock);
        free(ctx);
        return 0L;
    }
    ctx->thread_started = true;
    return (jlong)(uintptr_t)ctx;
}

JNIEXPORT void JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeUpdateDaemonConfig(
    JNIEnv *env, jclass clazz, jlong handle,
    jboolean enabled, jfloat minSwipeMm, jfloat edgeMarginMm, jfloat axisLockRatio,
    jint armStableMs, jint dropGraceMs, jboolean naturalDir, jboolean verticalEnabled,
    jboolean cooldownReleaseAll, jint backend
) {
    (void)env;
    (void)clazz;
    daemon_ctx_t *ctx = (daemon_ctx_t *)(uintptr_t)handle;
    if (!ctx) return;

    pthread_mutex_lock(&ctx->lock);
    ctx->cfg.enabled = (enabled == JNI_TRUE);
    ctx->cfg.min_swipe_mm = (float)minSwipeMm;
    ctx->cfg.edge_margin_mm = (float)edgeMarginMm;
    ctx->cfg.axis_lock_ratio = (float)axisLockRatio;
    ctx->cfg.arm_stable_ms = (int32_t)armStableMs;
    ctx->cfg.drop_grace_ms = (int32_t)dropGraceMs;
    ctx->cfg.natural_direction = (naturalDir == JNI_TRUE);
    ctx->cfg.vertical_enabled = (verticalEnabled == JNI_TRUE);
    ctx->cfg.cooldown_release_all = (cooldownReleaseAll == JNI_TRUE);
    ctx->cfg.backend = (trigger_backend_t)backend;
    ctx->config_dirty = true;
    pthread_mutex_unlock(&ctx->lock);
    wake_worker(ctx);
}

JNIEXPORT void JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeSetPaused(
    JNIEnv *env, jclass clazz, jlong handle, jboolean paused
) {
    (void)env;
    (void)clazz;
    daemon_ctx_t *ctx = (daemon_ctx_t *)(uintptr_t)handle;
    if (!ctx) return;
    pthread_mutex_lock(&ctx->lock);
    ctx->paused = (paused == JNI_TRUE);
    pthread_mutex_unlock(&ctx->lock);
    wake_worker(ctx);
}

JNIEXPORT jboolean JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeTriggerTest(
    JNIEnv *env, jclass clazz, jlong handle, jint gestureType
) {
    (void)env;
    (void)clazz;
    daemon_ctx_t *ctx = (daemon_ctx_t *)(uintptr_t)handle;
    if (!ctx) return JNI_FALSE;

    pthread_mutex_lock(&ctx->lock);
    trigger_ctx_t *trig = ctx->trig;
    bool nat = ctx->cfg.natural_direction;
    pthread_mutex_unlock(&ctx->lock);

    if (!trig) return JNI_FALSE;
    return (trigger_fire(trig, (gesture_type_t)gestureType, nat) == 0) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeGetStatus(
    JNIEnv *env, jclass clazz, jlong handle
) {
    (void)clazz;
    daemon_ctx_t *ctx = (daemon_ctx_t *)(uintptr_t)handle;
    if (!ctx) {
        return (*env)->NewStringUTF(env, "{\"running\":false}");
    }
    char buf[768];
    pthread_mutex_lock(&ctx->lock);
    snprintf(buf, sizeof(buf),
        "{\"running\":%s,\"paused\":%s,\"devicePath\":\"%s\",\"deviceName\":\"%s\",\"backend\":%d,\"triggerCount\":%llu,\"error\":\"%s\"}",
        ctx->running ? "true" : "false",
        ctx->paused ? "true" : "false",
        ctx->active_device,
        ctx->active_name,
        (int)ctx->active_backend,
        (unsigned long long)ctx->trigger_count,
        ctx->last_error);
    pthread_mutex_unlock(&ctx->lock);
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT void JNICALL
Java_com_meridian11_books_bentobar_gesture_GestureNative_nativeStopDaemon(
    JNIEnv *env, jclass clazz, jlong handle
) {
    (void)clazz;
    daemon_ctx_t *ctx = (daemon_ctx_t *)(uintptr_t)handle;
    if (!ctx) return;

    pthread_mutex_lock(&ctx->lock);
    ctx->stop_requested = true;
    pthread_mutex_unlock(&ctx->lock);
    wake_worker(ctx);

    if (ctx->thread_started) {
        pthread_join(ctx->thread, NULL);
        ctx->thread_started = false;
    }
    if (ctx->callback_ref && env) {
        (*env)->DeleteGlobalRef(env, ctx->callback_ref);
        ctx->callback_ref = NULL;
    }
    if (ctx->wake_pipe[0] >= 0) close(ctx->wake_pipe[0]);
    if (ctx->wake_pipe[1] >= 0) close(ctx->wake_pipe[1]);
    pthread_mutex_destroy(&ctx->lock);
    free(ctx);
}
