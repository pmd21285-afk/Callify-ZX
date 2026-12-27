package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.LruCache
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Structured diagnostic result for story & avatar image compression so the UI
 * can show accurate feedback instead of silently swallowing failures.
 */
data class ImageCompressionResult(
    val dataUrl: String? = null,
    val errorReason: String? = null,
    val mimeType: String? = null,
    val finalWidth: Int = 0,
    val finalHeight: Int = 0,
    val dataUrlLength: Int = 0,
    val usedFallback: Boolean = false
) {
    val isSuccess: Boolean get() = !dataUrl.isNullOrBlank()
}

/**
 * Zero-budget media helper for profile avatars and 24h photo stories.
 *
 * Compresses JPEG, PNG (including transparency), WebP, and HEIC/HEIF images into compact
 * JPEG data URIs that fit safely inside Firestore's 1 MiB document limit (Spark Free Plan —
 * no Blaze/Firebase Storage needed), while preserving EXIF orientation, preventing OOM on
 * 2GB RAM devices, and caching avatars locally for instant restart load.
 */
object CallifyMediaHelper {
    const val AVATAR_MAX_DIM_PX = 256
    const val AVATAR_MAX_DATA_URL_LEN = 88_000
    const val STORY_PHOTO_MAX_DIM_PX = 720
    const val STORY_PHOTO_MAX_DATA_URL_LEN = 250_000
    private const val MAX_SINGLE_READ_BYTES = 24 * 1024 * 1024 // 24 MB guard for 2GB RAM devices

    private const val LOCAL_AVATAR_FILE = "callify_self_avatar.jpg"

    // In-memory LRU cache (~6 MB) to prevent re-decoding base64 avatars/photos on every scroll
    private val bitmapCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun isDataImageUrl(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        return value.startsWith("data:image/jpeg;base64,") ||
            value.startsWith("data:image/png;base64,") ||
            value.startsWith("data:image/webp;base64,")
    }

    fun isRenderableImageRef(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        return isDataImageUrl(value) ||
            value.startsWith("http://") ||
            value.startsWith("https://") ||
            value.startsWith("content://") ||
            value.startsWith("file://")
    }

    fun decodeDataUrlBitmap(dataUrl: String?): Bitmap? {
        if (!isDataImageUrl(dataUrl) || dataUrl!!.length <= 100) return null
        val key = dataUrl
        val cacheKey = "${key.length}_${key.hashCode()}_${key.takeLast(16)}"
        bitmapCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return it }
        return try {
            val commaIdx = key.indexOf(',')
            if (commaIdx <= 0) return null
            val b64 = key.substring(commaIdx + 1)
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            bitmapCache.put(cacheKey, bmp)
            bmp
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            bitmapCache.evictAll()
            null
        }
    }

    /**
     * Reads a Photo Picker or file URI into a bounded byte array in a single pass so
     * transient content:// permissions or non-seekable streams never fail on a second open.
     * Falls back to ParcelFileDescriptor when openInputStream returns null.
     */
    private fun readUriBytesSafely(context: Context, uri: Uri): ByteArray? {
        // Attempt 1: ContentResolver.openInputStream
        val fromStream = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                readStreamBounded(input, MAX_SINGLE_READ_BYTES)
            }
        }.getOrNull()
        if (fromStream != null && fromStream.isNotEmpty()) return fromStream

        // Attempt 2: ParcelFileDescriptor fallback (helps some OEM gallery providers)
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                java.io.FileInputStream(pfd.fileDescriptor).use { fis ->
                    readStreamBounded(fis, MAX_SINGLE_READ_BYTES)
                }
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun readStreamBounded(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                return null // caller will fall back to streaming downsampled decode
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    /**
     * Computes power-of-two sample size so decoded width/height stay near targetMaxDim
     * without allocating full multi-megapixel bitmaps on 2GB RAM devices.
     */
    internal fun computeSampleSize(srcWidth: Int, srcHeight: Int, targetMaxDim: Int): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || targetMaxDim <= 0) return 1
        var sample = 1
        val maxSide = max(srcWidth, srcHeight)
        while ((maxSide / sample) > targetMaxDim * 2) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    /**
     * Flattens transparent PNG/WebP bitmaps onto a clean dark/white background before JPEG
     * encoding so alpha pixels never turn corrupted black or fail compression.
     */
    private fun ensureOpaqueSoftwareBitmap(bitmap: Bitmap, backgroundColor: Int = Color.BLACK): Bitmap {
        val needsFlatten = bitmap.hasAlpha() ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.RGBA_F16)
        if (!needsFlatten) return bitmap
        return runCatching {
            val safe = Bitmap.createBitmap(
                bitmap.width.coerceAtLeast(1),
                bitmap.height.coerceAtLeast(1),
                Bitmap.Config.RGB_565
            )
            val canvas = Canvas(safe)
            canvas.drawColor(backgroundColor)
            val drawSrc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                bitmap
            }
            canvas.drawBitmap(drawSrc, 0f, 0f, null)
            if (drawSrc !== bitmap) drawSrc.recycle()
            bitmap.recycle()
            safe
        }.getOrDefault(bitmap)
    }

    private fun applyExifMatrix(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
                if (it !== bitmap) bitmap.recycle()
            }
        }.getOrDefault(bitmap)
    }

    /**
     * Decodes a URI supporting JPEG, PNG, WebP, HEIC/HEIF, and large photos with
     * automatic EXIF orientation and low-RAM downsampling.
     */
    fun decodeUriWithExif(context: Context, uri: Uri, maxDimPx: Int): Bitmap? {
        return decodeUriWithDiagnostics(context, uri, maxDimPx).first
    }

    private fun decodeUriWithDiagnostics(
        context: Context,
        uri: Uri,
        maxDimPx: Int
    ): Pair<Bitmap?, Pair<String?, Boolean>> {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        var usedFallback = false

        // Path 1 (Android 9+ / API 28+): ImageDecoder natively handles JPEG, PNG, WebP,
        // HEIC/HEIF, AVIF, HDR screenshots, and applies EXIF orientation automatically.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decodedViaImageDecoder = runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val srcW = info.size.width
                    val srcH = info.size.height
                    val sample = computeSampleSize(srcW, srcH, maxDimPx)
                    if (sample > 1) {
                        decoder.setTargetSampleSize(sample)
                    } else if (max(srcW, srcH) > maxDimPx) {
                        val ratio = maxDimPx.toFloat() / max(srcW, srcH).toFloat()
                        decoder.setTargetSize(
                            (srcW * ratio).toInt().coerceAtLeast(1),
                            (srcH * ratio).toInt().coerceAtLeast(1)
                        )
                    }
                }
            }.getOrNull()
            if (decodedViaImageDecoder != null) {
                val opaque = ensureOpaqueSoftwareBitmap(decodedViaImageDecoder, Color.rgb(12, 20, 24))
                return Pair(scaleDownToMax(opaque, maxDimPx), Pair(mime, false))
            }
            usedFallback = true
        }

        // Path 2: Single-read byte buffer (handles non-seekable Photo Picker streams & JPEG/PNG/WebP)
        val bytes = readUriBytesSafely(context, uri)
        if (bytes != null && bytes.isNotEmpty()) {
            // Try ImageDecoder on ByteBuffer for HEIC/WebP when contentResolver source failed
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val fromBuf = runCatching {
                    val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.isMutableRequired = false
                        val sample = computeSampleSize(info.size.width, info.size.height, maxDimPx)
                        if (sample > 1) decoder.setTargetSampleSize(sample)
                    }
                }.getOrNull()
                if (fromBuf != null) {
                    val opaque = ensureOpaqueSoftwareBitmap(fromBuf, Color.rgb(12, 20, 24))
                    return Pair(scaleDownToMax(opaque, maxDimPx), Pair(mime, true))
                }
            }

            // BitmapFactory from bytes with progressive OOM-safe downsampling
            val decodedFromBytes = decodeBytesWithExif(bytes, maxDimPx)
            if (decodedFromBytes != null) {
                return Pair(decodedFromBytes, Pair(mime, true))
            }
        }

        // Path 3: Very large file (>24 MB) streaming decode fallback using BitmapFactory directly
        val streamed = runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return@runCatching null
            var sample = computeSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDimPx)
            var raw: Bitmap? = null
            for (retry in 0 until 4) {
                try {
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    raw = context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    }
                    if (raw != null) break
                } catch (_: OutOfMemoryError) {
                    bitmapCache.evictAll()
                    sample *= 2
                }
            }
            raw?.let {
                val orientation = readExifOrientation(context, uri)
                val oriented = applyExifMatrix(it, orientation)
                val opaque = ensureOpaqueSoftwareBitmap(oriented, Color.rgb(12, 20, 24))
                scaleDownToMax(opaque, maxDimPx)
            }
        }.getOrNull()

        if (streamed != null) {
            return Pair(streamed, Pair(mime, true))
        }

        return Pair(null, Pair(mime, usedFallback))
    }

    /**
     * Decodes raw image bytes with EXIF orientation and progressive OOM-safe downsampling.
     * Directly reusable in JVM/Robolectric unit tests.
     */
    internal fun decodeBytesWithExif(bytes: ByteArray, maxDimPx: Int): Bitmap? {
        if (bytes.size < 12) return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        var sample = if (boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0) {
            computeSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDimPx)
        } else {
            1
        }
        var raw: Bitmap? = null
        for (retry in 0 until 4) {
            try {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                if (raw != null) break
            } catch (_: OutOfMemoryError) {
                bitmapCache.evictAll()
                sample *= 2
            }
        }
        if (raw == null) return null
        val orientation = readExifOrientationFromBytes(bytes)
        val oriented = applyExifMatrix(raw, orientation)
        val opaque = ensureOpaqueSoftwareBitmap(oriented, Color.rgb(12, 20, 24))
        return scaleDownToMax(opaque, maxDimPx)
    }

    fun centerCropSquare(bitmap: Bitmap, targetSizePx: Int = AVATAR_MAX_DIM_PX, zoom: Float = 1f): Bitmap {
        val safeZoom = zoom.coerceIn(1f, 3f)
        val baseSide = min(bitmap.width, bitmap.height)
        val cropSide = (baseSide / safeZoom).toInt().coerceIn(1, baseSide)
        val left = ((bitmap.width - cropSide) / 2).coerceAtLeast(0)
        val top = ((bitmap.height - cropSide) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(bitmap, left, top, cropSide, cropSide)
        val finalDim = min(cropSide, targetSizePx)
        return if (cropped.width != finalDim || cropped.height != finalDim) {
            Bitmap.createScaledBitmap(cropped, finalDim, finalDim, true).also {
                if (it !== cropped) cropped.recycle()
            }
        } else {
            cropped
        }
    }

    fun scaleDownToMax(bitmap: Bitmap, maxDimPx: Int): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= maxDimPx) return bitmap
        val ratio = maxDimPx.toFloat() / maxSide.toFloat()
        val dstW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val dstH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, dstW, dstH, true).also {
            if (it !== bitmap) bitmap.recycle()
        }
    }

    /**
     * Compresses a Bitmap into a JPEG data URL strictly within [maxDataUrlLen].
     * Recycles intermediate bitmaps during multi-pass scaling to avoid heap spikes on 2GB RAM.
     */
    fun compressBitmapToDataUrl(
        bitmap: Bitmap,
        maxDataUrlLen: Int,
        initialQuality: Int = 74
    ): String? {
        return compressBitmapWithStats(bitmap, maxDataUrlLen, initialQuality).dataUrl
    }

    fun compressBitmapWithStats(
        bitmap: Bitmap,
        maxDataUrlLen: Int,
        initialQuality: Int = 74,
        mimeType: String? = null,
        usedFallback: Boolean = false
    ): ImageCompressionResult {
        var current = ensureOpaqueSoftwareBitmap(bitmap, Color.rgb(12, 20, 24))
        var ownsCurrent = current !== bitmap
        var quality = initialQuality.coerceIn(30, 92)
        val stream = ByteArrayOutputStream()
        try {
            for (attempt in 0 until 14) {
                stream.reset()
                val ok = current.compress(Bitmap.CompressFormat.JPEG, quality, stream)
                if (!ok) {
                    return ImageCompressionResult(
                        errorReason = "Device JPEG encoder rejected this image format.",
                        mimeType = mimeType,
                        usedFallback = usedFallback
                    )
                }
                val b64 = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
                val dataUrl = "data:image/jpeg;base64,$b64"
                if (dataUrl.length <= maxDataUrlLen) {
                    return ImageCompressionResult(
                        dataUrl = dataUrl,
                        mimeType = mimeType,
                        finalWidth = current.width,
                        finalHeight = current.height,
                        dataUrlLength = dataUrl.length,
                        usedFallback = usedFallback
                    )
                }
                if (quality > 36) {
                    quality -= 10
                } else {
                    val nextW = (current.width * 0.78f).toInt().coerceAtLeast(100)
                    val nextH = (current.height * 0.78f).toInt().coerceAtLeast(100)
                    if (nextW == current.width && nextH == current.height) break
                    val scaled = Bitmap.createScaledBitmap(current, nextW, nextH, true)
                    if (ownsCurrent && scaled !== current) {
                        current.recycle()
                    }
                    current = scaled
                    ownsCurrent = scaled !== bitmap
                }
            }

            // Last-resort guaranteed-size fallback (strictly <= maxDataUrlLen)
            for (dim in listOf(320, 240, 160, 110)) {
                val ratio = min(1f, dim.toFloat() / max(current.width, current.height).toFloat())
                val w = (current.width * ratio).toInt().coerceAtLeast(64)
                val h = (current.height * ratio).toInt().coerceAtLeast(64)
                val tiny = Bitmap.createScaledBitmap(current, w, h, true)
                stream.reset()
                val ok = tiny.compress(Bitmap.CompressFormat.JPEG, 28, stream)
                if (ok) {
                    val b64 = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
                    val dataUrl = "data:image/jpeg;base64,$b64"
                    if (dataUrl.length <= maxDataUrlLen) {
                        if (tiny !== current && tiny !== bitmap) tiny.recycle()
                        return ImageCompressionResult(
                            dataUrl = dataUrl,
                            mimeType = mimeType,
                            finalWidth = w,
                            finalHeight = h,
                            dataUrlLength = dataUrl.length,
                            usedFallback = true
                        )
                    }
                }
                if (tiny !== current && tiny !== bitmap) tiny.recycle()
            }

            return ImageCompressionResult(
                errorReason = "Compressed image still exceeded safe Firestore size limit.",
                mimeType = mimeType,
                usedFallback = usedFallback
            )
        } catch (_: OutOfMemoryError) {
            bitmapCache.evictAll()
            return ImageCompressionResult(
                errorReason = "Not enough memory to process this photo. Close other apps and try again.",
                mimeType = mimeType,
                usedFallback = usedFallback
            )
        } catch (e: Exception) {
            return ImageCompressionResult(
                errorReason = e.message?.take(120) ?: "Failed to compress image.",
                mimeType = mimeType,
                usedFallback = usedFallback
            )
        } finally {
            if (ownsCurrent && !current.isRecycled) {
                current.recycle()
            }
        }
    }

    fun compressAvatarDataUrl(context: Context, uri: Uri, zoom: Float = 1f): String? {
        return try {
            val decoded = decodeUriWithExif(context, uri, AVATAR_MAX_DIM_PX * 2) ?: return null
            val cropped = centerCropSquare(decoded, AVATAR_MAX_DIM_PX, zoom)
            if (cropped !== decoded && !decoded.isRecycled) decoded.recycle()
            compressBitmapToDataUrl(cropped, AVATAR_MAX_DATA_URL_LEN, initialQuality = 78)
        } catch (_: OutOfMemoryError) {
            bitmapCache.evictAll()
            null
        }
    }

    fun compressAvatarBitmapToDataUrl(bitmap: Bitmap, zoom: Float = 1f): String? {
        return try {
            val cropped = centerCropSquare(bitmap, AVATAR_MAX_DIM_PX, zoom)
            compressBitmapToDataUrl(cropped, AVATAR_MAX_DATA_URL_LEN, initialQuality = 78)
        } catch (_: OutOfMemoryError) {
            bitmapCache.evictAll()
            null
        }
    }

    fun compressStoryPhotoDataUrl(context: Context, uri: Uri): String? {
        return compressStoryPhotoWithDiagnostics(context, uri).dataUrl
    }

    fun compressStoryPhotoWithDiagnostics(context: Context, uri: Uri): ImageCompressionResult {
        return try {
            val (decoded, meta) = decodeUriWithDiagnostics(context, uri, STORY_PHOTO_MAX_DIM_PX)
            val (mime, usedFallback) = meta
            if (decoded == null) {
                val mimeLabel = mime?.substringAfter('/')?.uppercase() ?: "selected"
                return ImageCompressionResult(
                    errorReason = "Could not read $mimeLabel image. Check file format or pick another photo.",
                    mimeType = mime,
                    usedFallback = usedFallback
                )
            }
            compressBitmapWithStats(
                bitmap = decoded,
                maxDataUrlLen = STORY_PHOTO_MAX_DATA_URL_LEN,
                initialQuality = 74,
                mimeType = mime,
                usedFallback = usedFallback
            )
        } catch (_: SecurityException) {
            ImageCompressionResult(
                errorReason = "Permission expired for this photo. Please pick it again from Gallery."
            )
        } catch (_: OutOfMemoryError) {
            bitmapCache.evictAll()
            ImageCompressionResult(
                errorReason = "Not enough memory to process this photo. Close other apps and try again."
            )
        } catch (e: Exception) {
            ImageCompressionResult(
                errorReason = e.message?.take(120) ?: "Could not compress this image. Try another photo."
            )
        }
    }

    fun compressStoryBitmapToDataUrl(bitmap: Bitmap): String? {
        return try {
            val scaled = scaleDownToMax(bitmap, STORY_PHOTO_MAX_DIM_PX)
            compressBitmapToDataUrl(scaled, STORY_PHOTO_MAX_DATA_URL_LEN, initialQuality = 74)
        } catch (_: OutOfMemoryError) {
            bitmapCache.evictAll()
            null
        }
    }

    /**
     * Extracts a compact JPEG preview frame and duration from a selected local video
     * using zero-cost Android [MediaMetadataRetriever]. Keeps Firestore usage safely
     * under 250 KB (no Firebase Storage / Blaze required).
     */
    fun extractVideoThumbnailDataUrl(context: Context, uri: Uri): Pair<String, Long>? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L) ?: 0L
            val frameTimeUs = if (durationMs > 1000L) 500_000L else 0L
            val rawFrame = retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L)
                ?: return null
            val scaled = scaleDownToMax(rawFrame, STORY_PHOTO_MAX_DIM_PX)
            val dataUrl = compressBitmapToDataUrl(scaled, 180_000, initialQuality = 64) ?: return null
            Pair(dataUrl, (durationMs / 1000L).coerceAtLeast(0L))
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    fun saveBitmapToTempJpeg(context: Context, bitmap: Bitmap, prefix: String = "callify_cap"): Uri? {
        return runCatching {
            val file = File(context.cacheDir, "${prefix}_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            Uri.fromFile(file)
        }.getOrNull()
    }

    private fun scopedAvatarFileName(userId: String): String {
        val safeUid = userId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64).ifBlank { "default" }
        return "callify_avatar_$safeUid.jpg"
    }

    fun cacheSelfAvatarDataUrl(context: Context, dataUrl: String, userId: String = "") {
        runCatching {
            val comma = dataUrl.indexOf(',')
            if (comma <= 0) return
            val bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
            val targetName = if (userId.isNotBlank()) scopedAvatarFileName(userId) else LOCAL_AVATAR_FILE
            File(context.filesDir, targetName).writeBytes(bytes)
        }
    }

    fun loadCachedSelfAvatarFile(context: Context, userId: String = ""): File? {
        val targetName = if (userId.isNotBlank()) scopedAvatarFileName(userId) else LOCAL_AVATAR_FILE
        val f = File(context.filesDir, targetName)
        return if (f.exists() && f.length() > 0L) f else null
    }

    private fun readExifOrientation(context: Context, uri: Uri): Int {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun readExifOrientationFromBytes(bytes: ByteArray): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                ByteArrayInputStream(bytes).use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } else {
            ExifInterface.ORIENTATION_NORMAL
        }
    }
}
