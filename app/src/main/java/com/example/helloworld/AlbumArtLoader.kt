package com.example.helloworld

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.util.Size
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Loads embedded album art off the main thread. Uses ContentResolver.loadThumbnail
 * on Android 10+ and falls back to MediaMetadataRetriever on older versions (or
 * when no thumbnail is available). Requests are generation-guarded and cancelled
 * so a slow load for a skipped track can never replace the current track's art.
 */
class AlbumArtLoader(context: Context) {

    private val appContext = context.applicationContext
    private val executor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger(0)

    @Volatile
    private var currentSignal: CancellationSignal? = null

    fun load(uri: Uri, targetSizePx: Int, callback: (Bitmap?) -> Unit) {
        val requestId = generation.incrementAndGet()
        currentSignal?.cancel()
        val signal = CancellationSignal()
        currentSignal = signal
        val size = targetSizePx.coerceAtLeast(1)

        executor.execute {
            if (generation.get() != requestId || signal.isCanceled) return@execute
            val bitmap = try {
                loadBitmap(appContext, uri, size, signal)
            } catch (e: Exception) {
                null
            }
            if (bitmap == null) {
                if (generation.get() == requestId && !signal.isCanceled) {
                    postResult(requestId, null, callback)
                }
                return@execute
            }
            if (generation.get() != requestId || signal.isCanceled) {
                bitmap.recycle()
                return@execute
            }
            postResult(requestId, bitmap, callback)
        }
    }

    fun clear() {
        generation.incrementAndGet()
        currentSignal?.cancel()
        currentSignal = null
    }

    fun shutdown() {
        clear()
        executor.shutdownNow()
    }

    private fun postResult(requestId: Int, bitmap: Bitmap?, callback: (Bitmap?) -> Unit) {
        mainHandler.post {
            if (generation.get() == requestId) {
                callback(bitmap)
            } else {
                bitmap?.recycle()
            }
        }
    }

    private fun loadBitmap(
        context: Context,
        uri: Uri,
        targetSize: Int,
        signal: CancellationSignal
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val thumbnail = try {
                context.contentResolver.loadThumbnail(
                    uri,
                    Size(targetSize, targetSize),
                    signal
                )
            } catch (e: Exception) {
                null
            }
            if (signal.isCanceled) {
                thumbnail?.recycle()
                return null
            }
            if (thumbnail != null) {
                return downscale(thumbnail, targetSize)
            }
        }
        return loadEmbeddedPicture(context, uri, targetSize, signal)
    }

    private fun loadEmbeddedPicture(
        context: Context,
        uri: Uri,
        targetSize: Int,
        signal: CancellationSignal
    ): Bitmap? {
        if (signal.isCanceled) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            if (signal.isCanceled) return null
            val bytes = retriever.embeddedPicture ?: return null
            if (signal.isCanceled) return null
            decodeDownscaled(bytes, targetSize)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeDownscaled(bytes: ByteArray, targetSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return null

        var sampleSize = 1
        val maxDimension = maxOf(width, height)
        while (maxDimension / (sampleSize * 2) >= targetSize) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        return downscale(decoded, targetSize)
    }

    private fun downscale(bitmap: Bitmap, targetSize: Int): Bitmap {
        val maxDimension = maxOf(bitmap.width, bitmap.height)
        if (maxDimension <= targetSize) return bitmap
        val scale = targetSize.toFloat() / maxDimension
        val targetWidth = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val targetHeight = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        if (scaled !== bitmap) {
            bitmap.recycle()
        }
        return scaled
    }
}
