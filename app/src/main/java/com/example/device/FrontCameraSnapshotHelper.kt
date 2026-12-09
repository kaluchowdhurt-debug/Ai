package com.example.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.max

private const val TAG = "FrontCameraSnapshot"
private const val WARMUP_FRAMES_MIN = 4
private const val MAX_WARMUP_FRAMES = 8

object FrontCameraSnapshotHelper {

    /**
     * Captures a single well-exposed ephemeral in-memory frame from the front camera
     * after allowing CameraX auto-exposure to stabilize for a few frames, then immediately
     * unbinds CameraX so the sensor closes right away. Never writes images to storage.
     */
    suspend fun captureSingleFrame(
        context: Context,
        lifecycleOwner: LifecycleOwner
    ): Bitmap? {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return null

        return withTimeoutOrNull(3800L) {
            withContext(Dispatchers.Main) {
                captureInternal(context.applicationContext, lifecycleOwner)
            }
        }
    }

    private suspend fun captureInternal(
        appContext: Context,
        lifecycleOwner: LifecycleOwner
    ): Bitmap? = suspendCancellableCoroutine { cont ->
        val mainExecutor = ContextCompat.getMainExecutor(appContext)
        val analysisExecutor = Executors.newSingleThreadExecutor()
        val providerFuture = ProcessCameraProvider.getInstance(appContext)
        val captured = AtomicBoolean(false)
        val frameCounter = AtomicInteger(0)

        fun finish(provider: ProcessCameraProvider?, bitmap: Bitmap?) {
            try {
                provider?.unbindAll()
            } catch (_: Exception) {
            }
            analysisExecutor.shutdown()
            if (cont.isActive) {
                cont.resume(bitmap)
            }
        }

        providerFuture.addListener({
            val cameraProvider = try {
                providerFuture.get()
            } catch (e: Exception) {
                Log.w(TAG, "CameraProvider unavailable", e)
                finish(null, null)
                return@addListener
            }

            try {
                if (!cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    finish(cameraProvider, null)
                    return@addListener
                }

                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(480, 360),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                    if (captured.get()) {
                        imageProxy.close()
                        return@setAnalyzer
                    }

                    val count = frameCounter.incrementAndGet()
                    if (count < WARMUP_FRAMES_MIN) {
                        imageProxy.close()
                        return@setAnalyzer
                    }

                    val candidateBitmap = try {
                        val raw = imageProxy.toBitmap()
                        val rotation = imageProxy.imageInfo.rotationDegrees.toFloat()
                        scaleAndRotate(raw, rotation, maxDim = 448)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to decode front camera frame", e)
                        null
                    } finally {
                        imageProxy.close()
                    }

                    if (candidateBitmap == null) {
                        if (count >= MAX_WARMUP_FRAMES && captured.compareAndSet(false, true)) {
                            mainExecutor.execute { finish(cameraProvider, null) }
                        }
                        return@setAnalyzer
                    }

                    // Skip pitch-black frames while AE settles unless we've reached max attempts
                    if (isFrameTooDark(candidateBitmap) && count < MAX_WARMUP_FRAMES) {
                        candidateBitmap.recycle()
                        return@setAnalyzer
                    }

                    if (captured.compareAndSet(false, true)) {
                        mainExecutor.execute {
                            finish(cameraProvider, candidateBitmap)
                        }
                    } else {
                        candidateBitmap.recycle()
                    }
                }

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    imageAnalysis
                )

                cont.invokeOnCancellation {
                    mainExecutor.execute {
                        try {
                            cameraProvider.unbindAll()
                        } catch (_: Exception) {
                        }
                        analysisExecutor.shutdown()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Front camera binding failed", e)
                finish(cameraProvider, null)
            }
        }, mainExecutor)
    }

    private fun isFrameTooDark(bitmap: Bitmap): Boolean {
        val stepX = (bitmap.width / 8).coerceAtLeast(1)
        val stepY = (bitmap.height / 8).coerceAtLeast(1)
        var totalLuma = 0.0
        var samples = 0
        var y = stepY
        while (y < bitmap.height) {
            var x = stepX
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                totalLuma += 0.299 * Color.red(pixel) +
                    0.587 * Color.green(pixel) +
                    0.114 * Color.blue(pixel)
                samples++
                x += stepX
            }
            y += stepY
        }
        return samples > 0 && (totalLuma / samples) < 12.0
    }

    private fun scaleAndRotate(source: Bitmap, rotationDegrees: Float, maxDim: Int): Bitmap {
        val largest = max(source.width, source.height).coerceAtLeast(1)
        val scale = if (largest > maxDim) maxDim.toFloat() / largest.toFloat() else 1f
        val matrix = Matrix().apply {
            if (rotationDegrees != 0f) postRotate(rotationDegrees)
            if (scale < 1f) postScale(scale, scale)
        }
        val transformed = Bitmap.createBitmap(
            source,
            0,
            0,
            source.width,
            source.height,
            matrix,
            true
        )
        if (transformed != source) {
            source.recycle()
        }
        return transformed
    }
}
