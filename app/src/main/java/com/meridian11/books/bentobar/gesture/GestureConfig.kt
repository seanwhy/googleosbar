package com.meridian11.books.bentobar.gesture

import android.os.Parcel
import android.os.Parcelable
import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

enum class GestureBackend(val nativeId: Int, val key: String) {
    UINPUT(0, "uinput"),
    WMSHELL(1, "wmshell"),
    KEYCOMBO(2, "keycombo"),
    INJECT(3, "inject");

    companion object {
        fun fromKey(key: String?): GestureBackend =
            entries.firstOrNull { it.key == key } ?: UINPUT

        fun fromNativeId(id: Int): GestureBackend =
            entries.firstOrNull { it.nativeId == id } ?: UINPUT
    }
}

@Immutable
data class GestureConfig(
    val enabled: Boolean = false,
    val minSwipeMm: Float = DEFAULT_MIN_SWIPE_MM,
    val edgeMarginMm: Float = DEFAULT_EDGE_MARGIN_MM,
    val axisLockRatio: Float = DEFAULT_AXIS_LOCK_RATIO,
    val armStableMs: Int = DEFAULT_ARM_STABLE_MS,
    val dropGraceMs: Int = DEFAULT_DROP_GRACE_MS,
    val naturalDirection: Boolean = true,
    val verticalEnabled: Boolean = false,
    val cooldownReleaseAll: Boolean = true,
    val backend: GestureBackend = GestureBackend.UINPUT,
    val devicePath: String = "",
) : Parcelable {

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(if (enabled) 1 else 0)
        dest.writeFloat(minSwipeMm)
        dest.writeFloat(edgeMarginMm)
        dest.writeFloat(axisLockRatio)
        dest.writeInt(armStableMs)
        dest.writeInt(dropGraceMs)
        dest.writeInt(if (naturalDirection) 1 else 0)
        dest.writeInt(if (verticalEnabled) 1 else 0)
        dest.writeInt(if (cooldownReleaseAll) 1 else 0)
        dest.writeInt(backend.nativeId)
        dest.writeString(devicePath)
    }

    companion object {
        const val DEFAULT_MIN_SWIPE_MM = 16.0f
        const val DEFAULT_EDGE_MARGIN_MM = 6.0f
        const val DEFAULT_AXIS_LOCK_RATIO = 1.6f
        const val DEFAULT_ARM_STABLE_MS = 25
        const val DEFAULT_DROP_GRACE_MS = 60

        const val GESTURE_NONE = 0
        const val GESTURE_SWIPE_LEFT = 1
        const val GESTURE_SWIPE_RIGHT = 2
        const val GESTURE_SWIPE_UP = 3
        const val GESTURE_SWIPE_DOWN = 4

        @JvmField
        val CREATOR: Parcelable.Creator<GestureConfig> = object : Parcelable.Creator<GestureConfig> {
            override fun createFromParcel(source: Parcel): GestureConfig = GestureConfig(
                enabled = source.readInt() != 0,
                minSwipeMm = source.readFloat(),
                edgeMarginMm = source.readFloat(),
                axisLockRatio = source.readFloat(),
                armStableMs = source.readInt(),
                dropGraceMs = source.readInt(),
                naturalDirection = source.readInt() != 0,
                verticalEnabled = source.readInt() != 0,
                cooldownReleaseAll = source.readInt() != 0,
                backend = GestureBackend.fromNativeId(source.readInt()),
                devicePath = source.readString().orEmpty(),
            )

            override fun newArray(size: Int): Array<GestureConfig?> = arrayOfNulls(size)
        }
    }
}

@Immutable
data class GestureStatus(
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuGranted: Boolean = false,
    val serviceBound: Boolean = false,
    val daemonRunning: Boolean = false,
    val paused: Boolean = false,
    val devicePath: String = "",
    val deviceName: String = "",
    val error: String = "",
    val lastGesture: Int = GestureConfig.GESTURE_NONE,
    val triggerCount: Long = 0L,
    val probedDevicesJson: String = "[]",
)

/** Pure rules & JSON codecs for touchpad gesture configuration and device gating. */
object GestureRules {
    private val json = Json { ignoreUnknownKeys = true }

    fun clampMinSwipeMm(value: Float): Float = value.takeIf { it.isFinite() }?.coerceIn(8f, 40f) ?: GestureConfig.DEFAULT_MIN_SWIPE_MM
    fun clampEdgeMarginMm(value: Float): Float = value.takeIf { it.isFinite() }?.coerceIn(0f, 15f) ?: GestureConfig.DEFAULT_EDGE_MARGIN_MM
    fun clampAxisLockRatio(value: Float): Float = value.takeIf { it.isFinite() }?.coerceIn(1.2f, 2.5f) ?: GestureConfig.DEFAULT_AXIS_LOCK_RATIO
    fun clampArmStableMs(value: Int): Int = value.coerceIn(0, 150)
    fun clampDropGraceMs(value: Int): Int = value.coerceIn(0, 200)

    fun sanitized(cfg: GestureConfig): GestureConfig = cfg.copy(
        minSwipeMm = clampMinSwipeMm(cfg.minSwipeMm),
        edgeMarginMm = clampEdgeMarginMm(cfg.edgeMarginMm),
        axisLockRatio = clampAxisLockRatio(cfg.axisLockRatio),
        armStableMs = clampArmStableMs(cfg.armStableMs),
        dropGraceMs = clampDropGraceMs(cfg.dropGraceMs),
        devicePath = cfg.devicePath.trim().take(256),
    )

    fun shouldRunDaemon(config: GestureConfig, shizukuAlive: Boolean, shizukuGranted: Boolean): Boolean =
        config.enabled && shizukuAlive && shizukuGranted

    fun shouldPauseForDeviceState(interactive: Boolean, keyguardLocked: Boolean): Boolean =
        !interactive || keyguardLocked

    fun desktopDeltaForGesture(gestureType: Int, naturalDirection: Boolean): Int = when (gestureType) {
        GestureConfig.GESTURE_SWIPE_LEFT -> if (naturalDirection) +1 else -1
        GestureConfig.GESTURE_SWIPE_RIGHT -> if (naturalDirection) -1 else +1
        else -> 0
    }

    fun toJson(config: GestureConfig): String {
        val c = sanitized(config)
        return buildJsonObject {
            put("enabled", c.enabled)
            put("minSwipeMm", c.minSwipeMm)
            put("edgeMarginMm", c.edgeMarginMm)
            put("axisLockRatio", c.axisLockRatio)
            put("armStableMs", c.armStableMs)
            put("dropGraceMs", c.dropGraceMs)
            put("naturalDirection", c.naturalDirection)
            put("verticalEnabled", c.verticalEnabled)
            put("cooldownReleaseAll", c.cooldownReleaseAll)
            put("backend", c.backend.key)
            put("devicePath", c.devicePath)
        }.toString()
    }

    fun fromJson(raw: String?): GestureConfig {
        if (raw.isNullOrBlank()) return GestureConfig()
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return GestureConfig()
        val d = GestureConfig()
        fun bool(k: String, def: Boolean) = (obj[k] as? JsonPrimitive)?.booleanOrNull ?: def
        fun flt(k: String, def: Float) = (obj[k] as? JsonPrimitive)?.floatOrNull ?: def
        fun int(k: String, def: Int) = (obj[k] as? JsonPrimitive)?.intOrNull ?: def
        fun str(k: String, def: String) = (obj[k] as? JsonPrimitive)?.content ?: def
        return sanitized(
            GestureConfig(
                enabled = bool("enabled", d.enabled),
                minSwipeMm = flt("minSwipeMm", d.minSwipeMm),
                edgeMarginMm = flt("edgeMarginMm", d.edgeMarginMm),
                axisLockRatio = flt("axisLockRatio", d.axisLockRatio),
                armStableMs = int("armStableMs", d.armStableMs),
                dropGraceMs = int("dropGraceMs", d.dropGraceMs),
                naturalDirection = bool("naturalDirection", d.naturalDirection),
                verticalEnabled = bool("verticalEnabled", d.verticalEnabled),
                cooldownReleaseAll = bool("cooldownReleaseAll", d.cooldownReleaseAll),
                backend = GestureBackend.fromKey(str("backend", d.backend.key)),
                devicePath = str("devicePath", d.devicePath),
            )
        )
    }
}
