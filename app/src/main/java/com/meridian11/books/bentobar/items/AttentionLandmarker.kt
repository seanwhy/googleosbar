package com.meridian11.books.bentobar.items

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker

/** Analyzes an upright, unmirrored camera frame for face presence, 3D head pose, and eye gaze. */
internal interface FaceAnalyzer {
    fun analyze(bitmap: Bitmap, timestampMs: Long): FaceSample
    fun close()
}

/**
 * On-device MediaPipe Face Landmarker wrapper (100% offline, bundled `face_landmarker.task`).
 * Uses [RunningMode.IMAGE] so every 3-4 FPS frame runs full detection and immediately recovers
 * when the user looks back, and selects the largest/closest face when multiple people appear.
 */
internal class MediaPipeFaceAnalyzer(context: Context) : FaceAnalyzer {
    private val landmarker: FaceLandmarker

    init {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("face_landmarker.task")
            .build()
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.IMAGE)
            .setNumFaces(2)
            .setMinFaceDetectionConfidence(0.35f)
            .setMinFacePresenceConfidence(0.35f)
            .setMinTrackingConfidence(0.35f)
            .setOutputFaceBlendshapes(true)
            .setOutputFacialTransformationMatrixes(true)
            .build()
        landmarker = FaceLandmarker.createFromOptions(context, options)
    }

    override fun analyze(bitmap: Bitmap, timestampMs: Long): FaceSample {
        return try {
            val mpImage = BitmapImageBuilder(bitmap).build()
            val result = landmarker.detect(mpImage)
            val allLandmarks = result.faceLandmarks()
            if (allLandmarks.isEmpty()) return FaceSample(present = false)

            // Pick the face with largest bounding box area (primary user closest to screen).
            var bestIdx = 0
            var bestArea = -1f
            var bestLeft = 0f
            var bestTop = 0f
            var bestRight = 0f
            var bestBottom = 0f

            for (i in allLandmarks.indices) {
                val lm = allLandmarks[i]
                if (lm.isEmpty()) continue
                var minX = 1f
                var minY = 1f
                var maxX = 0f
                var maxY = 0f
                for (p in lm) {
                    val x = p.x().coerceIn(0f, 1f)
                    val y = p.y().coerceIn(0f, 1f)
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (x > maxX) maxX = x
                    if (y > maxY) maxY = y
                }
                val area = (maxX - minX) * (maxY - minY)
                if (area > bestArea) {
                    bestArea = area
                    bestIdx = i
                    bestLeft = minX
                    bestTop = minY
                    bestRight = maxX
                    bestBottom = maxY
                }
            }

            if (bestArea <= 0f) return FaceSample(present = false)

            val matricesOpt = result.facialTransformationMatrixes()
            val matrix = if (matricesOpt.isPresent && bestIdx < matricesOpt.get().size) {
                matricesOpt.get()[bestIdx]
            } else {
                return FaceSample(present = false)
            }

            val blendshapesOpt = result.faceBlendshapes()
            val blendMap = if (blendshapesOpt.isPresent && bestIdx < blendshapesOpt.get().size) {
                blendshapesOpt.get()[bestIdx].associate { it.categoryName() to it.score() }
            } else {
                emptyMap()
            }

            val lm = allLandmarks[bestIdx]
            val noseTip = lm.getOrNull(1)?.let { it.x().coerceIn(0f, 1f) to it.y().coerceIn(0f, 1f) }
            var leftIris: Pair<Float, Float>? = null
            var rightIris: Pair<Float, Float>? = null
            var irisGaze: Pair<Float, Float>? = null

            if (lm.size >= 478) {
                fun pt(idx: Int) = lm[idx].x().coerceIn(0f, 1f) to lm[idx].y().coerceIn(0f, 1f)
                val a1 = pt(33)
                val a2 = pt(133)
                val b1 = pt(362)
                val b2 = pt(263)
                val i468 = pt(468)
                val i473 = pt(473)

                fun distSq(p: Pair<Float, Float>, q: Pair<Float, Float>): Float {
                    val dx = p.first - q.first
                    val dy = p.second - q.second
                    return dx * dx + dy * dy
                }
                val midA = ((a1.first + a2.first) * 0.5f) to ((a1.second + a2.second) * 0.5f)
                val pair468ToA = distSq(midA, i468) <= distSq(midA, i473)
                val irisA = if (pair468ToA) i468 else i473
                val irisB = if (pair468ToA) i473 else i468
                leftIris = i468
                rightIris = i473

                val aspect = if (bitmap.height > 0) bitmap.width.toFloat() / bitmap.height.toFloat() else 16f / 9f
                irisGaze = AttentionRules.extractIrisGaze(a1, a2, irisA, b1, b2, irisB, aspect)
            }

            val pose = AttentionRules.extractPose(matrix, blendMap, irisGaze)
            FaceSample(
                present = true,
                pose = pose,
                boxLeft = bestLeft,
                boxTop = bestTop,
                boxRight = bestRight,
                boxBottom = bestBottom,
                noseTip = noseTip,
                leftIris = leftIris,
                rightIris = rightIris,
            )
        } catch (t: Throwable) {
            Log.w(Env.TAG, "attention: landmarker failed: ${t.javaClass.simpleName}: ${t.message}")
            FaceSample(present = false)
        }
    }

    override fun close() {
        runCatching { landmarker.close() }
    }
}
