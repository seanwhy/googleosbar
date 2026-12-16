package com.meridian11.books.bentobar.items

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import kotlin.math.roundToInt

/** Analyzes an upright, unmirrored camera frame for raised-hand poses and 21-point landmarks (up to 2 hands). */
internal interface HandAnalyzer {
    fun analyze(bitmap: Bitmap, timestampMs: Long): HandFrameSample
    fun close()
}

/**
 * On-device MediaPipe Hand Landmarker wrapper (100% offline, bundled `hand_landmarker.task`).
 * Downscales large 720p frames to max width 512 px for low-latency wave & dual-hand X tracking.
 */
internal class MediaPipeHandAnalyzer(context: Context) : HandAnalyzer {
    private val landmarker: HandLandmarker

    init {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .build()
        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.IMAGE)
            .setNumHands(2)
            .setMinHandDetectionConfidence(0.35f)
            .setMinHandPresenceConfidence(0.35f)
            .setMinTrackingConfidence(0.35f)
            .build()
        landmarker = HandLandmarker.createFromOptions(context, options)
    }

    override fun analyze(bitmap: Bitmap, timestampMs: Long): HandFrameSample {
        var scaled: Bitmap? = null
        return try {
            val target = if (bitmap.width > MAX_ANALYSIS_WIDTH && bitmap.height > 0) {
                val targetHeight = ((bitmap.height.toFloat() * MAX_ANALYSIS_WIDTH) / bitmap.width.toFloat())
                    .roundToInt()
                    .coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, MAX_ANALYSIS_WIDTH, targetHeight, true).also {
                    scaled = it
                }
            } else {
                bitmap
            }
            val mpImage = BitmapImageBuilder(target).build()
            val result = landmarker.detect(mpImage)
            val hands = result.landmarks()
            if (hands.isEmpty()) return HandFrameSample()
            val aspect = if (target.height > 0) target.width.toFloat() / target.height.toFloat() else 16f / 9f
            val samples = hands.mapNotNull { handPts ->
                if (handPts.size < 21) return@mapNotNull null
                val pts = handPts.map { it.x().coerceIn(0f, 1f) to it.y().coerceIn(0f, 1f) }
                WaveGestureRules.fromLandmarks(pts, aspect)
            }
            HandFrameSample(samples)
        } catch (t: Throwable) {
            Log.w(Env.TAG, "attention: hand landmarker failed: ${t.javaClass.simpleName}: ${t.message}")
            HandFrameSample()
        } finally {
            val tmp = scaled
            if (tmp != null && tmp !== bitmap) {
                runCatching { tmp.recycle() }
            }
        }
    }

    override fun close() {
        runCatching { landmarker.close() }
    }

    private companion object {
        const val MAX_ANALYSIS_WIDTH = 512
    }
}
