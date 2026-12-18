# BentoBar Native 4-Finger Touchpad Gesture Engine (`native/gesture`)

Pure C11 Linux Multi-Touch Protocol Type B (`EV_ABS` MT-B) recognition core paired with a non-exclusive `evdev` reader, `/dev/uinput` virtual keyboard emitter, `wm shell desktopmode` / `input keycombination` fallbacks, JNI bridge (`libgb_gesture.so`), and standalone `gb_gesture_d` CLI daemon.

## Design Goals

1. **Zero Interference with 1–3 Finger System Gestures**: Opens the touchpad device node with `O_RDONLY | O_NONBLOCK | O_CLOEXEC` and **never** calls `EVIOCGRAB`. Native scrolling, tap-to-click, cursor movement, and 3-finger gestures continue unaltered.
2. **No Root / No System Modifications**: Ships cleanly inside the normal APK (`lib/<abi>/libgb_gesture.so` with 16 KB ELF page alignment) and runs inside a Shizuku `UserService` (`uid=2000`, `shell` privileges).
3. **Strict MT-B Precision**:
   - Retains contacts even when landing frames emit `ABS_MT_PRESSURE == 0`.
   - Accumulates frame-by-frame mean `(dx, dy)` only when `active_count == 4` and all 4 `tracking_id` values match the previous `SYN_REPORT` frame, preventing synthetic centroid jumps during staggered finger landing or lift.
   - Enforces `edge_margin_mm` (`6.0 mm` default) only on `IDLE -> CANDIDATE` entry (latched for that 4-finger set), never cancelling an already-`ARMED` swipe that travels to the bezel.
   - Enforces `arm_stable_ms` (`25 ms`), `drop_grace_ms` (`60 ms` for a 1-finger micro-drop once `ARMED`), `axis_lock_ratio` (`1.6`), `SYN_DROPPED` clean state reset, and release-all cooldown.
4. **Clean Hardware Teardown**:
   - Virtual keyboard device opens via `UI_DEV_SETUP` (`BUS_VIRTUAL`) exposing strictly `{KEY_LEFTMETA, KEY_LEFTCTRL, KEY_LEFTBRACE, KEY_RIGHTBRACE}` (no `KEY_A..Z`, no `EV_REP`), waits `150 ms` after `UI_DEV_CREATE`, releases all keys and calls `UI_DEV_DESTROY` on stop, signal, or Shizuku `IBinder.linkToDeath`.

## Directory Layout

- `gesture_types.h` / `gesture_engine.h` / `gesture_engine.c`: Pure ISO C11 MT-B state machine.
- `evdev_reader.h` / `evdev_reader.c`: Non-exclusive touchpad discovery under `/dev/input/event*` and `absinfo` extraction.
- `trigger.h` / `trigger_uinput.c` / `trigger_wmshell.c` / `trigger_keycombo.c`: Desktop navigation dispatch backends.
- `main.c`: Standalone CLI binary (`gb_gesture_d`) with `--probe`, `--replay`, `--dry-run`, and live daemon flags.
- `jni_bridge.c`: Android JNI bindings for `GestureNative`.
- `fixtures/`: Synthetic MT-B `getevent -lt` captures for regression testing.
- `test_gesture_engine.c`: Host C11 test suite (all fixtures + synthetic edge cases).

## Host C11 Build & Tests

```bash
cmake -S native/gesture -B build-host
cmake --build build-host -j"$(nproc)"
ctest --test-dir build-host --output-on-failure -V
```

## Cross-Compiling Standalone `gb_gesture_d` (`arm64-v8a`)

```bash
"$ANDROID_HOME/cmake/3.31.6/bin/cmake" -S native/gesture -B build-arm64 -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_HOME/ndk/27.3.13750724/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-34 \
  -DCMAKE_BUILD_TYPE=Release \
  -DGB_BUILD_DAEMON=ON
"$ANDROID_HOME/cmake/3.31.6/bin/cmake" --build build-arm64
```

## On-Device CLI Verification (`adb shell`)

```bash
adb push build-arm64/gb_gesture_d /data/local/tmp/gb_gesture_d
adb shell chmod +x /data/local/tmp/gb_gesture_d

# Auto-detect touchpad candidate and inspect absinfo
adb shell /data/local/tmp/gb_gesture_d --probe

# Dry-run recognition on live hardware (does not create /dev/uinput)
adb shell /data/local/tmp/gb_gesture_d --dry-run --verbose

# Live /dev/uinput backend
adb shell /data/local/tmp/gb_gesture_d --backend uinput --verbose

# Fallback wm shell desktopmode backend
adb shell /data/local/tmp/gb_gesture_d --backend wmshell --verbose
```
