package com.milu.music.asmr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.abs

/**
 * Generates an atmospheric gradient album cover for ASMR tracks that lack remote or embedded
 * artwork, so full-screen player artwork and its dynamic flow background look polished and cohesive.
 */
internal object AsmrArtisticCover {
    private data class CoverPalette(
        val topLeft: Int,
        val bottomRight: Int,
        val glowPrimary: Int,
        val glowSecondary: Int,
        val accent: Int,
    )

    private val PALETTES = listOf(
        // Midnight Lavender
        CoverPalette(0xFF1F1C3A.toInt(), 0xFF47366B.toInt(), 0xAA9E7BFF.toInt(), 0x88E58CD6.toInt(), 0xFFDCCBFF.toInt()),
        // Dusk Rose
        CoverPalette(0xFF331D2C.toInt(), 0xFF6B3A54.toInt(), 0xAAE88FA9.toInt(), 0x88F4B898.toInt(), 0xFFFFDCE6.toInt()),
        // Ocean Mist
        CoverPalette(0xFF15293B.toInt(), 0xFF285573.toInt(), 0xAA5CC6E8.toInt(), 0x887A9EFF.toInt(), 0xFFD0F0FF.toInt()),
        // Emerald Velvet
        CoverPalette(0xFF142E2B.toInt(), 0xFF265C52.toInt(), 0xAA5CD4B3.toInt(), 0x8893D69A.toInt(), 0xFFD5FAEE.toInt()),
        // Warm Amber Dusk
        CoverPalette(0xFF34221C.toInt(), 0xFF734430.toInt(), 0xAAF2A66E.toInt(), 0x88E87A82.toInt(), 0xFFFFE5CC.toInt()),
        // Twilight Indigo
        CoverPalette(0xFF161E38.toInt(), 0xFF30447A.toInt(), 0xAA7AA2FF.toInt(), 0x8864DFDF.toInt(), 0xFFD9E6FF.toInt()),
        // Plum Berry
        CoverPalette(0xFF2B1833.toInt(), 0xFF5D2E63.toInt(), 0xAAD47CE6.toInt(), 0x88FF94B2.toInt(), 0xFFF3D4FF.toInt()),
        // Soft Slate Teal
        CoverPalette(0xFF1C2B33.toInt(), 0xFF3E5E6B.toInt(), 0xAA88C4D4.toInt(), 0x88B2A4E8.toInt(), 0xFFE0F2F7.toInt()),
    )

    fun render(
        seedKey: String,
        title: String,
        subtitle: String,
        targetSizePx: Int,
    ): Bitmap {
        val size = targetSizePx.coerceIn(192, 768)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val s = size.toFloat()

        val palette = PALETTES[abs(seedKey.hashCode()) % PALETTES.size]

        // 1. Diagonal velvety gradient base.
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                s,
                s,
                palette.topLeft,
                palette.bottomRight,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, s, s, basePaint)

        // 2. Dual ambient aurora glows (gives DynamicFlowBackground rich, balanced colors).
        val glow1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                s * 0.78f,
                s * 0.24f,
                s * 0.68f,
                intArrayOf(palette.glowPrimary, Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, s, s, glow1)

        val glow2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                s * 0.18f,
                s * 0.76f,
                s * 0.62f,
                intArrayOf(palette.glowSecondary, Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, s, s, glow2)

        // 3. Subtle concentric acoustic / vinyl rings.
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = palette.accent
            strokeWidth = (s * 0.0032f).coerceAtLeast(1.2f)
        }
        val cx = s * 0.70f
        val cy = s * 0.34f
        val radii = floatArrayOf(0.14f, 0.22f, 0.31f, 0.42f, 0.54f)
        val alphas = intArrayOf(58, 42, 30, 20, 13)
        for (i in radii.indices) {
            ringPaint.alpha = alphas[i]
            canvas.drawCircle(cx, cy, s * radii[i], ringPaint)
        }

        // 4. Soft editorial watermark monogram in upper right.
        val cleanTitle = sanitizeCoverTitle(title)
        val cleanSub = sanitizeCoverTitle(subtitle).takeIf { it != cleanTitle }.orEmpty()
        val monogram = cleanTitle.firstOrNull { !it.isWhitespace() && it != '[' && it != '【' }
            ?.uppercaseChar()?.toString() ?: "♪"
        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            alpha = 34
            textSize = s * 0.44f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(monogram, s * 0.70f, s * 0.48f, monoPaint)

        // 5. Gentle bottom scrim so typography remains crisp on any glow.
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                s * 0.48f,
                0f,
                s,
                Color.TRANSPARENT,
                0x8C0B0B12.toInt(),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, s * 0.48f, s, s, scrimPaint)

        // 6. Clean editorial typography anchored at bottom-left.
        val pad = s * 0.085f
        val textWidth = (s - pad * 2f).toInt().coerceAtLeast(64)

        val accentBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            alpha = 210
        }
        val barWidth = s * 0.11f
        val barHeight = (s * 0.0085f).coerceAtLeast(2.5f)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = s * 0.072f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val titleLayout = StaticLayout.Builder
            .obtain(cleanTitle, 0, cleanTitle.length, titlePaint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, 1.15f)
            .build()

        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(205, 255, 255, 255)
            textSize = s * 0.044f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val subLayout = if (cleanSub.isNotEmpty()) {
            StaticLayout.Builder
                .obtain(cleanSub, 0, cleanSub.length, subPaint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setMaxLines(1)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
        } else {
            null
        }

        val subHeight = subLayout?.height?.toFloat() ?: 0f
        val subGap = if (subLayout != null) s * 0.022f else 0f
        val barGap = s * 0.032f
        val totalTextHeight = barHeight + barGap + titleLayout.height + subGap + subHeight
        var cursorY = s - pad - totalTextHeight

        canvas.drawRoundRect(
            pad,
            cursorY,
            pad + barWidth,
            cursorY + barHeight,
            barHeight / 2f,
            barHeight / 2f,
            accentBarPaint,
        )
        cursorY += barHeight + barGap

        canvas.save()
        canvas.translate(pad, cursorY)
        titleLayout.draw(canvas)
        canvas.restore()
        cursorY += titleLayout.height + subGap

        if (subLayout != null) {
            canvas.save()
            canvas.translate(pad, cursorY)
            subLayout.draw(canvas)
            canvas.restore()
        }

        return bitmap
    }

    private fun sanitizeCoverTitle(raw: String): String =
        raw.trim()
            .replace(Regex("\\.(mp3|wav|flac|m4a|aac|ogg|opus|wma)$", RegexOption.IGNORE_CASE), "")
            .ifBlank { "ASMR" }
}
