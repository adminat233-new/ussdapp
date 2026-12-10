package com.ussdapp.relay

import android.content.Context
import android.content.res.Configuration
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.YuvImage
import android.hardware.Camera
import android.os.Handler
import android.os.HandlerThread
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The Android side of the desktop app's MJPEG camera path: 320x240, JPEG
 * quality 55, about 12 frames per second - the same shape `voip_camera.py`
 * produces for the Windows app, so both ends display a frame the other has
 * always been able to decode.
 *
 * Frames are handed to [onFrame] on one sender thread, and a frame that
 * arrives while the previous one is still being written is dropped rather
 * than queued. The relay socket is the slower end; a camera backlog would only
 * add latency to a live picture.
 */
class RelayVideoCamera(
    private val context: Context,
    private val onFrame: (jpeg: ByteArray) -> Unit
) {
    companion object {
        private const val TARGET_WIDTH = 320
        private const val TARGET_HEIGHT = 240
        private const val JPEG_QUALITY = 55
        private const val MIN_FRAME_MS = 83L      // ~12 fps, same as the desktop helper
    }

    private var camera: Camera? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val sender = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ussd-relay-video-tx").apply { isDaemon = true }
    }
    private val sending = AtomicBoolean(false)
    private var lastFrameAt = 0L
    private var previewWidth = TARGET_WIDTH
    private var previewHeight = TARGET_HEIGHT
    private var rotateToPortrait = false

    @Volatile private var running = false

    /** Opens the camera and starts producing frames. Returns false with [failure] set. */
    @Volatile var failure: String? = null
        private set

    fun start(): Boolean {
        if (running) return true
        failure = null
        val worker = HandlerThread("ussd-relay-camera").apply { start() }
        thread = worker
        val looperHandler = Handler(worker.looper)
        handler = looperHandler
        val ready = java.util.concurrent.CountDownLatch(1)
        looperHandler.post {
            try {
                val opened = openCamera()
                camera = opened
                running = true
            } catch (error: Exception) {
                failure = error.message ?: "the camera could not be opened"
            } finally {
                ready.countDown()
            }
        }
        ready.await(5, java.util.concurrent.TimeUnit.SECONDS)
        if (!running) {
            stop()
            return false
        }
        return true
    }

    private fun preferredCameraId(): Int {
        val info = Camera.CameraInfo()
        var fallback = -1
        val count = try {
            Camera.getNumberOfCameras()
        } catch (_: Exception) {
            0
        }
        for (id in 0 until count) {
            Camera.getCameraInfo(id, info)
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) return id
            if (fallback < 0) fallback = id
        }
        return if (fallback >= 0) fallback else 0
    }

    private fun openCamera(): Camera {
        val opened = Camera.open(preferredCameraId())
        try {
            val parameters = opened.parameters
            if (parameters.supportedPreviewSizes != null) {
                val supported = parameters.supportedPreviewSizes
                val exact = supported.firstOrNull {
                    it.width == TARGET_WIDTH && it.height == TARGET_HEIGHT
                } ?: supported.minByOrNull {
                    Math.abs(it.width - TARGET_WIDTH) + Math.abs(it.height - TARGET_HEIGHT)
                }
                if (exact != null) parameters.setPreviewSize(exact.width, exact.height)
            }
            parameters.previewFormat = ImageFormat.NV21
            opened.parameters = parameters
            val size = opened.parameters.previewSize ?: throw IllegalStateException("The camera reported no preview size.")
            previewWidth = size.width
            previewHeight = size.height
            rotateToPortrait = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            try {
                opened.setPreviewTexture(SurfaceTexture(0))
            } catch (_: Exception) {
                // A detached SurfaceTexture is the usual trick for capturing
                // without a visible preview; a camera that refuses it can still
                // deliver preview callbacks with no display attached.
                opened.setPreviewDisplay(null)
            }
            val bufferSize = previewWidth * previewHeight * ImageFormat.getBitsPerPixel(ImageFormat.NV21) / 8
            val buffer = ByteArray(bufferSize)
            opened.addCallbackBuffer(buffer)
            opened.setPreviewCallbackWithBuffer { data, source ->
                if (data == null) return@setPreviewCallbackWithBuffer
                handleFrame(data, source)
            }
            opened.startPreview()
            return opened
        } catch (error: Exception) {
            try {
                opened.release()
            } catch (_: Exception) {
            }
            throw error
        }
    }

    private fun handleFrame(data: ByteArray, source: Camera) {
        if (!running) {
            source.addCallbackBuffer(data)
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastFrameAt < MIN_FRAME_MS) {
            source.addCallbackBuffer(data)
            return
        }
        lastFrameAt = now
        val jpeg = try {
            encode(data)
        } catch (_: Exception) {
            null
        } finally {
            // The camera buffer is reused immediately; encoding copied what it
            // needed before this point.
            source.addCallbackBuffer(data)
        }
        if (jpeg == null || jpeg.isEmpty()) return
        if (!sending.compareAndSet(false, true)) return
        sender.execute {
            try {
                onFrame(jpeg)
            } catch (_: Exception) {
            } finally {
                sending.set(false)
            }
        }
    }

    private fun encode(data: ByteArray): ByteArray? {
        val pixels = if (rotateToPortrait) rotateNv21(data, previewWidth, previewHeight) else data
        val width = if (rotateToPortrait) previewHeight else previewWidth
        val height = if (rotateToPortrait) previewWidth else previewHeight
        val out = ByteArrayOutputStream(24 * 1024)
        val image = YuvImage(pixels, ImageFormat.NV21, width, height, null)
        if (!image.compressToJpeg(Rect(0, 0, width, height), JPEG_QUALITY, out)) return null
        return out.toByteArray()
    }

    /**
     * 90-degree clockwise NV21 rotation so a phone held upright sends an
     * upright picture. The Y and interleaved VU planes are rotated separately;
     * copying them in one pass would shear the colours.
     */
    private fun rotateNv21(data: ByteArray, width: Int, height: Int): ByteArray {
        val expected = width * height * 3 / 2
        if (data.size < expected) return data
        val out = ByteArray(expected)
        var index = 0
        for (x in 0 until height) {
            for (y in 0 until width) {
                out[index++] = data[(height - 1 - x) * width + y]
            }
        }
        val frameSize = width * height
        var uv = frameSize
        for (x in 0 until height / 2) {
            for (y in 0 until width / 2) {
                val source = frameSize + (height - 2 - x * 2) * width + y * 2
                out[uv++] = data[source]
                out[uv++] = data[source + 1]
            }
        }
        return out
    }

    fun stop() {
        running = false
        val worker = thread
        handler?.post {
            try {
                camera?.setPreviewCallbackWithBuffer(null)
                camera?.stopPreview()
            } catch (_: Exception) {
            }
            try {
                camera?.release()
            } catch (_: Exception) {
            }
            camera = null
            worker?.quitSafely()
        }
        handler = null
        thread = null
        sender.shutdownNow()
    }
}
