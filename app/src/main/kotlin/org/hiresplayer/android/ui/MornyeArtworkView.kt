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
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.view.View
import org.hiresplayer.core.theme.SonoraDesignTokens
import org.hiresplayer.core.theme.StudioColorTokens
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Mornye-inspired expressive cover artwork view (`24dp` hero radius or `10dp` thumbnail).
 * Extracts real embedded album art via `MediaMetadataRetriever` when available on disk;
 * otherwise renders deterministic organic-geometric cover art harmonized to each track ID
 * with a subtle breathing scale when playing (respecting `reducedMotion`).
 */
class MornyeArtworkView(
    context: Context,
    private val cornerRadiusDp: Float = 24f,
    private val showAmbientHalo: Boolean = true,
    private val compactThumbnail: Boolean = false
) : View(context) {

    var tokens: StudioColorTokens = SonoraDesignTokens.DARK
        set(value) {
            field = value
            invalidate()
        }

    var isPlaying: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var reducedMotion: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private var trackId: String = "demo-1"
    private var trackTitle: String = "SonoraOboe"
    private var formatBadge: String = "FLAC · 24/96"
    private var embeddedBitmap: Bitmap? = null
    private var currentScale: Float = 1.0f
    private var phase: Float = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val monogramPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE
    }
    private val clipPath = Path()
    private val rect = RectF()
    private val wavePath = Path()

    fun bindTrack(id: String, title: String, filePath: String?, badge: String) {
        val idChanged = (id != trackId)
        trackId = id
        trackTitle = title
        formatBadge = badge
        if (idChanged) {
            embeddedBitmap = loadEmbeddedArtwork(filePath)
        }
        invalidate()
    }

    fun tickAnimation(deltaMs: Long) {
        val targetScale = if (isPlaying || reducedMotion || compactThumbnail) 1.0f else 0.94f
        currentScale += (targetScale - currentScale) * 0.16f
        if (isPlaying && !reducedMotion && !compactThumbnail) {
            phase += (deltaMs.coerceIn(16L, 250L) / 1000f) * 1.4f
        }
        invalidate()
    }

    private fun loadEmbeddedArtwork(filePath: String?): Bitmap? {
        if (filePath.isNullOrBlank() || !File(filePath).exists()) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(filePath)
            val bytes = retriever.embeddedPicture ?: return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val side = min(w, h)
        val haloMargin = if (showAmbientHalo && !compactThumbnail) StudioUiChrome.dpF(context, 14f) else 0f
        val artSize = (side - haloMargin * 2f).coerceAtLeast(16f) * currentScale
        val left = (w - artSize) / 2f
        val top = (h - artSize) / 2f
        val radius = StudioUiChrome.dpF(context, cornerRadiusDp) * currentScale

        val seed = abs(trackId.hashCode())
        val baseHueShift = (seed % 48) - 24
        val artPrimary = shiftTone(tokens.primaryContainer, baseHueShift)
        val artAccent = shiftTone(tokens.accentPrimary, -baseHueShift / 2)
        val artTeal = shiftTone(tokens.accentHiRes, baseHueShift / 2)

        // Subtle ambient radial halo behind hero artwork (Mornye mood backdrop)
        if (showAmbientHalo && !compactThumbnail) {
            val haloAlpha = if (isPlaying) 0x55 else 0x30
            val haloColor = (tokens.accentPrimary and 0x00FFFFFF) or (haloAlpha shl 24)
            val transparent = tokens.accentPrimary and 0x00FFFFFF
            fillPaint.shader = RadialGradient(
                w / 2f, h / 2f, side * 0.56f,
                haloColor, transparent, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(w / 2f, h / 2f, side * 0.56f, fillPaint)
            fillPaint.shader = null
        }

        // Clip rounded square artwork
        rect.set(left, top, left + artSize, top + artSize)
        clipPath.reset()
        clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        val bmp = embeddedBitmap
        if (bmp != null) {
            canvas.drawBitmap(bmp, null, rect, fillPaint)
        } else {
            // Deterministic tonal botanical-acoustic artwork
            fillPaint.shader = LinearGradient(
                left, top, left + artSize, top + artSize,
                intArrayOf(artPrimary, tokens.bgSurface, shiftTone(artTeal, -45)),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect, fillPaint)
            fillPaint.shader = null

            // Sculptural M3 organic orb
            val orbR = artSize * (0.34f + if (!compactThumbnail && isPlaying && !reducedMotion) sin(phase) * 0.025f else 0f)
            val orbX = left + artSize * (0.32f + (seed % 35) / 100f)
            val orbY = top + artSize * (0.34f + ((seed / 7) % 28) / 100f)
            fillPaint.shader = RadialGradient(
                orbX, orbY, orbR * 1.15f,
                (artAccent and 0x00FFFFFF) or 0xAA000000.toInt(),
                (artAccent and 0x00FFFFFF) or 0x08000000,
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(orbX, orbY, orbR * 1.15f, fillPaint)
            fillPaint.shader = null

            // Secondary acoustic rings
            strokePaint.strokeWidth = if (compactThumbnail) 1.5f else StudioUiChrome.dpF(context, 1.4f)
            strokePaint.color = (artTeal and 0x00FFFFFF) or 0x66000000
            for (k in 1..3) {
                val rr = artSize * (0.20f + k * 0.13f)
                val ox = left + artSize * 0.55f + (if (!compactThumbnail) cos(phase + k) * 4f else 0f)
                val oy = top + artSize * 0.62f
                canvas.drawCircle(ox, oy, rr, strokePaint)
            }

            if (!compactThumbnail) {
                // Flowing horizon sine ribbons
                wavePath.reset()
                val baseWaveY = top + artSize * 0.72f
                val amp = artSize * 0.055f
                val steps = 36
                for (i in 0..steps) {
                    val t = i.toFloat() / steps
                    val x = left + t * artSize
                    val y = baseWaveY + sin(t * Math.PI * 3.0 + phase + (seed % 10)).toFloat() * amp
                    if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                }
                strokePaint.strokeWidth = StudioUiChrome.dpF(context, 2.2f)
                strokePaint.color = (tokens.onPrimaryContainer and 0x00FFFFFF) or 0xCC000000.toInt()
                canvas.drawPath(wavePath, strokePaint)

                // Crisp monogram + quality stamp centered gently
                val initials = trackTitle.split(" ").filter { it.isNotBlank() }
                    .take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "SO" }
                monogramPaint.color = tokens.onPrimaryContainer
                monogramPaint.textSize = artSize * 0.22f
                canvas.drawText(initials, left + artSize / 2f, top + artSize * 0.48f, monogramPaint)

                badgePaint.color = (tokens.onPrimaryContainer and 0x00FFFFFF) or 0xCC000000.toInt()
                badgePaint.textSize = StudioUiChrome.spF(context, 10f)
                canvas.drawText(formatBadge, left + artSize / 2f, top + artSize * 0.90f, badgePaint)
            } else {
                val initial = trackTitle.firstOrNull()?.uppercase() ?: "S"
                monogramPaint.color = tokens.onPrimaryContainer
                monogramPaint.textSize = artSize * 0.42f
                canvas.drawText(initial, left + artSize / 2f, top + artSize * 0.65f, monogramPaint)
            }
        }

        canvas.restore()

        // Crisp subtle tonal outline around artwork
        strokePaint.strokeWidth = StudioUiChrome.dpF(context, 1f).coerceAtLeast(1f)
        strokePaint.color = (tokens.borderSubtle and 0x00FFFFFF) or 0x80000000.toInt()
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
    }

    private fun shiftTone(color: Int, delta: Int): Int {
        val r = (Color.red(color) + delta).coerceIn(0, 255)
        val g = (Color.green(color) + delta).coerceIn(0, 255)
        val b = (Color.blue(color) + delta / 2).coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
