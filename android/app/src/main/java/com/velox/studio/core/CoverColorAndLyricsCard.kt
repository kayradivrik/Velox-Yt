package com.velox.studio.core

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

/**
 * Pure Android Bitmap Dominant Accent Color Extractor (zero external Palette dependency!).
 * Samples a downscaled cover image, scores non-muddy vibrant pixels in HSV space, and clamps
 * brightness/saturation so the resulting accent always pops cleanly on dark studio surfaces.
 */
object CoverColorExtractor {

    fun extractAccentArgb(bitmap: Bitmap): Int {
        val scaled = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        val hsv = FloatArray(3)
        var bestScore = -1f
        var bestHue = 0f
        var bestSat = 0.72f
        var bestVal = 0.85f

        for (y in 4 until 20) {
            for (x in 4 until 20) {
                val px = scaled.getPixel(x, y)
                Color.colorToHSV(px, hsv)
                val sat = hsv[1]
                val v = hsv[2]
                // Skip near-black letterboxes, muddy grays, and blown-out white
                if (v < 0.18f || v > 0.96f || sat < 0.22f) continue
                val score = sat * 1.6f + (1f - kotlin.math.abs(v - 0.62f))
                if (score > bestScore) {
                    bestScore = score
                    bestHue = hsv[0]
                    bestSat = sat
                    bestVal = v
                }
            }
        }
        if (scaled !== bitmap) scaled.recycle()
        if (bestScore < 0f) return 0xFFDC2626.toInt() // Fallback VELOX Crimson

        // Clamp into a crisp, readable flagship accent band
        val finalHsv = floatArrayOf(
            bestHue,
            bestSat.coerceIn(0.48f, 0.82f),
            bestVal.coerceIn(0.68f, 0.92f)
        )
        return Color.HSVToColor(finalHsv)
    }

    suspend fun loadCoverBitmap(
        httpClient: OkHttpClient,
        localCoverPath: String,
        thumbnailUrl: String
    ): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            if (localCoverPath.isNotBlank()) {
                val f = File(localCoverPath)
                if (f.exists() && f.length() > 0L) {
                    return@runCatching decodeSampledFile(f)
                }
            }
            if (thumbnailUrl.isNotBlank()) {
                val req = Request.Builder()
                    .url(thumbnailUrl)
                    .header("User-Agent", UniversalMediaExtractor.BROWSER_UA)
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val bytes = resp.body?.bytes() ?: return@use null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) sample *= 2
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                }
            } else null
        }.getOrNull()
    }

    private fun decodeSampledFile(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }
}

/**
 * 100% On-Device 1080x1920 Spotify-Grade Lyrics Share Card Renderer.
 * Draws a museum-clean Instagram Story / WhatsApp PNG using native Android Canvas
 * and shares it via FileProvider with zero server roundtrips!
 */
object LyricsCardRenderer {

    suspend fun renderAndShareCard(
        context: Context,
        httpClient: OkHttpClient,
        title: String,
        artist: String,
        lines: List<String>,
        localCoverPath: String,
        thumbnailUrl: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanLines = lines.map { it.trim() }.filter { it.isNotBlank() }.take(4)
            if (cleanLines.isEmpty()) error("Select at least 1 lyric line")

            val coverBmp = CoverColorExtractor.loadCoverBitmap(httpClient, localCoverPath, thumbnailUrl)
            val accentColor = if (coverBmp != null) CoverColorExtractor.extractAccentArgb(coverBmp) else 0xFFDC2626.toInt()
            val hsv = FloatArray(3).also { Color.colorToHSV(accentColor, it) }
            val topBg = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.78f).coerceIn(0.35f, 0.72f), 0.38f))
            val botBg = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.65f).coerceIn(0.28f, 0.60f), 0.10f))
            val cardTop = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.72f).coerceIn(0.35f, 0.68f), 0.28f))
            val cardBot = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.58f).coerceIn(0.25f, 0.55f), 0.16f))

            val w = 1080
            val h = 1920
            val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(outBmp)

            // 1. Rich full-bleed ambient Story gradient backdrop
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), topBg, botBg, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

            // 2. Centered Editorial Floating Card
            val cardLeft = 86f
            val cardRight = w - 86f
            val cardWidth = (cardRight - cardLeft).toInt()
            val textWidth = cardWidth - 136

            val lyricsText = cleanLines.joinToString("\n\n")
            val lyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = when {
                    lyricsText.length > 170 -> 44f
                    lyricsText.length > 100 -> 52f
                    else -> 60f
                }
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val lyricLayout = StaticLayout.Builder
                .obtain(lyricsText, 0, lyricsText.length, lyricPaint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(12f, 1.0f)
                .build()

            val headerHeight = 156
            val footerHeight = 90
            val cardHeight = (headerHeight + lyricLayout.height + footerHeight + 130).coerceIn(660, 1460)
            val cardTopY = ((h - cardHeight) / 2f)
            val cardRect = RectF(cardLeft, cardTopY, cardRight, cardTopY + cardHeight)

            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(cardLeft, cardTopY, cardRight, cardRect.bottom, cardTop, cardBot, Shader.TileMode.CLAMP)
                setShadowLayer(48f, 0f, 24f, Color.argb(120, 0, 0, 0))
            }
            canvas.drawRoundRect(cardRect, 52f, 52f, cardPaint)

            // Subtle crisp hairline highlight border
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = Color.argb(46, 255, 255, 255)
            }
            canvas.drawRoundRect(cardRect, 52f, 52f, borderPaint)

            // 3. Album Art Thumbnail (square center-cropped to remove YouTube letterbox bars)
            val padX = cardLeft + 68f
            val padTop = cardTopY + 68f
            val artSize = 112
            if (coverBmp != null) {
                val cropSide = (minOf(coverBmp.width, coverBmp.height) * 0.74f).toInt().coerceAtLeast(1)
                val cx = (coverBmp.width - cropSide) / 2
                val cy = (coverBmp.height - cropSide) / 2
                val src = Rect(cx, cy, cx + cropSide, cy + cropSide)
                val dst = RectF(padX, padTop, padX + artSize, padTop + artSize)
                val saveCount = canvas.save()
                val clipPath = android.graphics.Path().apply {
                    addRoundRect(dst, 22f, 22f, android.graphics.Path.Direction.CW)
                }
                canvas.clipPath(clipPath)
                canvas.drawBitmap(coverBmp, src, dst, Paint(Paint.FILTER_BITMAP_FLAG))
                canvas.restoreToCount(saveCount)
                coverBmp.recycle()
            }

            // 4. Clean Song Title + Artist
            val (cleanTitle, cleanArtist) = LyricsEngine.cleanDisplayMetadata(title, artist)
            val metaX = padX + artSize + 32f
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 36f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(185, 255, 255, 255)
                textSize = 28f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val maxMetaChars = 28
            val dispTitle = if (cleanTitle.length > maxMetaChars) cleanTitle.take(maxMetaChars - 1) + "…" else cleanTitle
            val dispArtist = if (cleanArtist.length > maxMetaChars) cleanArtist.take(maxMetaChars - 1) + "…" else cleanArtist
            canvas.drawText(dispTitle, metaX, padTop + 48f, titlePaint)
            canvas.drawText(dispArtist, metaX, padTop + 94f, artistPaint)

            // 5. Selected Lyric Lines
            canvas.save()
            canvas.translate(padX, padTop + artSize + 64f)
            lyricLayout.draw(canvas)
            canvas.restore()

            // 6. Discreet Minimal VELOX Signature
            val sigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(135, 255, 255, 255)
                textSize = 26f
                letterSpacing = 0.22f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            canvas.drawText("VELOX", padX, cardRect.bottom - 52f, sigPaint)

            // Save to FileProvider-shared cache directory
            val outDir = File(context.cacheDir, "shared_cards").apply { mkdirs() }
            val outFile = File(outDir, "velox_lyrics_${System.currentTimeMillis()}.png")
            FileOutputStream(outFile).use { fos ->
                outBmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
                fos.flush()
            }
            outBmp.recycle()

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, "$cleanTitle — $cleanArtist")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(shareIntent, "VELOX Lyrics Card").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            outFile
        }
    }
}
