// SPDX-License-Identifier: MIT
package org.hiresplayer.android.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import org.hiresplayer.core.theme.SonoraDesignTokens
import org.hiresplayer.core.theme.StudioColorTokens
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min

/**
 * Bounded LRU cache and background decoder for embedded album artwork.
 * Eliminates synchronous `MediaMetadataRetriever` / `BitmapFactory` I/O on the main thread
 * and downsamples covers cleanly (`inSampleSize`) to prevent OOMs on large Hi-Res FLAC art.
 */
private object ArtworkCache {
    private const val MAX_CACHE_KB = 8 * 1024
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "SonoraArtwork").apply { isDaemon = true }
    }
    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    fun getCached(cacheKey: String): Bitmap? = cache.get(cacheKey)

    fun loadAsync(
        context: Context,
        filePath: String,
        targetPx: Int,
        cacheKey: String,
        onLoaded: (Bitmap?) -> Unit
    ) {
        val existing = cache.get(cacheKey)
        if (existing != null) {
            onLoaded(existing)
            return
        }
        val appContext = context.applicationContext
        executor.execute {
            val bitmap = decodeEmbeddedArtwork(appContext, filePath, targetPx)
            if (bitmap != null) {
                cache.put(cacheKey, bitmap)
            }
            mainHandler.post { onLoaded(bitmap) }
        }
    }

    private fun decodeEmbeddedArtwork(context: Context, filePath: String, targetPx: Int): Bitmap? {
        val isContentUri = filePath.startsWith("content://")
        if (!isContentUri && !File(filePath).exists()) return null
        val retriever = MediaMetadataRetriever()
        return try {
            if (isContentUri) {
                retriever.setDataSource(context, Uri.parse(filePath))
            } else {
                retriever.setDataSource(filePath)
            }
            val bytes = retriever.embeddedPicture ?: return null
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
            var sampleSize = 1
            val maxDim = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
            if (maxDim > targetPx) {
                val halfMax = maxDim / 2
                while ((halfMax / sampleSize) >= targetPx) {
                    sampleSize *= 2
                }
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize.coerceAtLeast(1)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }
}

/**
 * Calm, architectural cover artwork view (`24dp` hero radius or `10dp` thumbnail).
 * Decodes real embedded album art asynchronously via [ArtworkCache] when present on disk or `content://`;
 * otherwise renders a clean tonal studio sleeve with hairline acoustic grooves, quiet medium monogram,
 * and technical format stamp — zero glowing halos or pulsing blobs.
 */
class MornyeArtworkView(
    context: Context,
    private val cornerRadiusDp: Float = 24f,
    @Suppress("UNUSED_PARAMETER") private val showAmbientHalo: Boolean = false,
    private val compactThumbnail: Boolean = false
) : View(context) {

    var tokens: StudioColorTokens = SonoraDesignTokens.DARK
        set(value) {
            field = value
            invalidate()
        }

    var isPlaying: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (reducedMotion || compactThumbnail) {
                    currentScale = 1.0f
                }
                invalidate()
            }
        }

    var reducedMotion: Boolean = false
        set(value) {
            field = value
            if (value) currentScale = 1.0f
            invalidate()
        }

    private var trackId: String = "demo-1"
    private var trackTitle: String = "SonoraOboe"
    private var formatBadge: String = "FLAC · 24/96"
    private var embeddedBitmap: Bitmap? = null
    private var currentScale: Float = 1.0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val monogramPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE
    }
    private val clipPath = Path()
    private val rect = RectF()
    private val upperBandRect = RectF()
    private val linePath = Path()

    fun bindTrack(id: String, title: String, filePath: String?, badge: String) {
        val idChanged = (id != trackId)
        val badgeChanged = (badge != formatBadge)
        val titleChanged = (title != trackTitle)
        trackId = id
        trackTitle = title
        formatBadge = badge
        if (idChanged) {
            embeddedBitmap = null
            if (!filePath.isNullOrBlank()) {
                val targetPx = if (compactThumbnail) 128 else 512
                val cacheKey = "$id@$targetPx"
                val cached = ArtworkCache.getCached(cacheKey)
                if (cached != null) {
                    embeddedBitmap = cached
                } else {
                    val requestedId = id
                    ArtworkCache.loadAsync(context, filePath, targetPx, cacheKey) { bmp ->
                        if (bmp != null && trackId == requestedId && isAttachedToWindow) {
                            embeddedBitmap = bmp
                            invalidate()
                        }
                    }
                }
            }
        }
        if (idChanged || badgeChanged || titleChanged) {
            invalidate()
        }
    }

    /** Advances only the brief play/pause scale settle and stops invalidating once settled. */
    fun tickAnimation(@Suppress("UNUSED_PARAMETER") deltaMs: Long) {
        val targetScale = if (isPlaying || reducedMotion || compactThumbnail) 1.0f else 0.96f
        val diff = targetScale - currentScale
        if (abs(diff) < 0.002f) {
            if (currentScale != targetScale) {
                currentScale = targetScale
                invalidate()
            }
            return
        }
        currentScale += diff * 0.22f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val side = min(w, h)
        val pad = if (compactThumbnail) 0f else StudioUiChrome.dpF(context, 4f)
        val artSize = (side - pad * 2f).coerceAtLeast(16f) * currentScale
        val left = (w - artSize) / 2f
        val top = (h - artSize) / 2f
        val radius = StudioUiChrome.dpF(context, cornerRadiusDp) * currentScale

        val seed = abs(trackId.hashCode())
        val toneShift = (seed % 20) - 10
        val topTone = shiftTone(tokens.primaryContainer, toneShift)
        val bottomTone = shiftTone(tokens.bgSurface, -toneShift / 2)

        rect.set(left, top, left + artSize, top + artSize)
        clipPath.reset()
        clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        val bmp = embeddedBitmap
        if (bmp != null) {
            canvas.drawBitmap(bmp, null, rect, fillPaint)
        } else {
            // Quiet neutral tonal gradient within the same sage/graphite ramp
            fillPaint.shader = LinearGradient(
                left, top, left, top + artSize,
                topTone, bottomTone,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect, fillPaint)
            fillPaint.shader = null

            // Architectural bipartite band (subtle studio sleeve geometry)
            val splitY = top + artSize * (0.58f + ((seed % 5) * 0.02f))
            upperBandRect.set(left, splitY, left + artSize, top + artSize)
            fillPaint.color = (tokens.bgElevated and 0x00FFFFFF) or 0x66000000
            canvas.drawRect(upperBandRect, fillPaint)

            // Static hairline acoustic grooves (8–12% opacity, no pulsing/glow)
            val strokePx = StudioUiChrome.dpF(context, if (compactThumbnail) 1f else 1.2f).coerceAtLeast(1f)
            strokePaint.strokeWidth = strokePx
            strokePaint.color = (tokens.onPrimaryContainer and 0x00FFFFFF) or 0x20000000
            val grooveCx = left + artSize * 0.5f
            val grooveCy = top + artSize * (if (compactThumbnail) 0.5f else 0.44f)
            val ringCount = if (compactThumbnail) 2 else 4
            for (k in 1..ringCount) {
                val r = artSize * (0.16f + k * (if (compactThumbnail) 0.18f else 0.11f))
                canvas.drawCircle(grooveCx, grooveCy, r, strokePaint)
            }

            if (!compactThumbnail) {
                // Crisp horizontal reference hairline across sleeve
                strokePaint.color = (tokens.onPrimaryContainer and 0x00FFFFFF) or 0x38000000
                linePath.reset()
                linePath.moveTo(left + artSize * 0.12f, splitY)
                linePath.lineTo(left + artSize * 0.88f, splitY)
                canvas.drawPath(linePath, strokePaint)

                // Calm medium-weight monogram centered inside groove ring
                val initials = trackTitle.split(" ").filter { it.isNotBlank() }
                    .take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "SO" }
                monogramPaint.color = tokens.onPrimaryContainer
                monogramPaint.textSize = artSize * 0.21f
                val monoOffset = (monogramPaint.descent() + monogramPaint.ascent()) * 0.5f
                canvas.drawText(initials, grooveCx, grooveCy - monoOffset, monogramPaint)

                // Technical format stamp (>= 11sp mono for legibility)
                badgePaint.color = tokens.inkMuted
                badgePaint.textSize = StudioUiChrome.spF(context, 11f)
                badgePaint.fontFeatureSettings = "tnum"
                canvas.drawText(formatBadge, grooveCx, top + artSize * 0.84f, badgePaint)
            } else {
                val initial = trackTitle.firstOrNull()?.uppercase() ?: "S"
                monogramPaint.color = tokens.onPrimaryContainer
                monogramPaint.textSize = artSize * 0.42f
                val monoOffset = (monogramPaint.descent() + monogramPaint.ascent()) * 0.5f
                canvas.drawText(initial, grooveCx, grooveCy - monoOffset, monogramPaint)
            }
        }

        canvas.restore()

        // Quiet outer hairline frame
        strokePaint.strokeWidth = StudioUiChrome.dpF(context, 1f).coerceAtLeast(1f)
        strokePaint.color = (tokens.inkPrimary and 0x00FFFFFF) or 0x1A000000
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
    }

    private fun shiftTone(color: Int, delta: Int): Int {
        val r = (Color.red(color) + delta).coerceIn(0, 255)
        val g = (Color.green(color) + delta).coerceIn(0, 255)
        val b = (Color.blue(color) + delta / 2).coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
