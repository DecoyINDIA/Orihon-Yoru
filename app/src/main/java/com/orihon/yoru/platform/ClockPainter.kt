package com.orihon.yoru.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.format.DateFormat
import com.orihon.yoru.R
import com.orihon.yoru.core.ClockAlignment
import com.orihon.yoru.core.ClockColour
import com.orihon.yoru.core.ClockFace
import com.orihon.yoru.core.ClockFormatter
import com.orihon.yoru.core.ClockLayout
import com.orihon.yoru.core.ClockSettings
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Draws Orihon's wallpaper clock over a complete Yoru scene. The geometry follows
 * Orihon's renderer (type scale, tracking, alignment margins and the date above the
 * time) so a clock reads the same in both apps; the colours are Yoru's own.
 * Blocking font loading is cached per instance. Use one instance per renderer thread.
 */
class ClockPainter(private val context: Context) {
    private val faces = HashMap<ClockFace, Typeface>()
    private val numeralPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    private fun face(face: ClockFace): Typeface = faces.getOrPut(face) {
        context.resources.getFont(when (face) {
            ClockFace.FRAUNCES_LIGHT -> R.font.fraunces_light
            ClockFace.FRAUNCES_SOFT -> R.font.fraunces_soft
            ClockFace.INSTRUMENT_MEDIUM -> R.font.instrument_medium
            ClockFace.DOTO -> R.font.doto
            ClockFace.IBM_PLEX_MONO -> R.font.ibm_plex_mono_medium
            ClockFace.BARLOW_CONDENSED -> R.font.barlow_condensed_medium
        })
    }

    private val labelFace: Typeface by lazy { context.resources.getFont(R.font.instrument_sans) }

    /** Paper Edge or Night, whichever keeps the most contrast across the clock zone of [art]. */
    fun autoColour(art: Bitmap?, canvasWidth: Int, canvasHeight: Int, placement: ArtPlacement? = null): Int {
        if (art == null || art.isRecycled) return PAPER_EDGE
        val zone = placement ?: ArtPlacement(0f, 0f, canvasWidth.toFloat(), canvasHeight.toFloat())
        val scaleX = art.width / zone.width
        val scaleY = art.height / zone.height
        val left = ((0f - zone.left) * scaleX).toInt().coerceIn(0, art.width - 1)
        val right = ((canvasWidth - zone.left) * scaleX).toInt().coerceIn(left + 1, art.width)
        val top = ((0f - zone.top) * scaleY).toInt().coerceIn(0, art.height - 1)
        val bottom = ((canvasHeight * .55f - zone.top) * scaleY).toInt().coerceIn(top + 1, art.height)
        val edge = luminance(PAPER_EDGE)
        val night = luminance(NIGHT)
        var minEdge = Double.POSITIVE_INFINITY
        var minNight = Double.POSITIVE_INFINITY
        val step = max(1, min(right - left, bottom - top) / 96)
        val row = IntArray(right - left)
        var y = top
        while (y < bottom) {
            art.getPixels(row, 0, row.size, left, y, row.size, 1)
            var x = 0
            while (x < row.size) {
                val light = luminance(row[x])
                minEdge = min(minEdge, (max(edge, light) + .05) / (min(edge, light) + .05))
                minNight = min(minNight, (max(night, light) + .05) / (min(night, light) + .05))
                x += step
            }
            y += step
        }
        return if (minEdge >= minNight) PAPER_EDGE else NIGHT
    }

    fun draw(canvas: Canvas, settings: ClockSettings, now: ZonedDateTime, autoColour: Int = PAPER_EDGE) {
        val config = settings.normalized()
        if (!config.visible) return
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        if (width <= 0f || height <= 0f) return
        val text = ClockFormatter.format(now.toLocalDateTime(), config, Locale.getDefault(),
            DateFormat.is24HourFormat(context))
        val colour = if (config.colour == ClockColour.LAMPLIGHT) LAMPLIGHT else autoColour
        val top = height * config.verticalFraction
        if (config.showsTime) {
            val stacked = config.layout == ClockLayout.STACKED
            val base = if (stacked) min(width * .30f, height * .195f) else min(width * .21f, height * .30f)
            var size = base * config.sizeScale
            numeralPaint.typeface = face(config.face)
            numeralPaint.color = colour
            val lines = if (stacked) listOf(text.hours, text.minutes) else listOf(text.inline)
            // A large stacked or wide clock still fits inside the canvas instead of clipping.
            numeralPaint.textSize = size
            val widest = lines.maxOf { lineWidth(it, size) }
            if (widest > width * .84f) size *= width * .84f / widest
            numeralPaint.textSize = size
            val metrics = numeralPaint.fontMetrics
            val bottom = top - metrics.ascent + (lines.size - 1) * size * .90f + metrics.descent
            val shift = if (bottom > height) bottom - height else 0f
            lines.forEachIndexed { index, line ->
                val tracking = -size * .03f
                var x = when (config.alignment) {
                    ClockAlignment.LEFT -> width * .08f
                    ClockAlignment.CENTRE -> (width - lineWidth(line, size)) / 2f
                    ClockAlignment.RIGHT -> width * .92f - lineWidth(line, size)
                }
                val baseline = top - shift - metrics.ascent + index * size * .90f
                line.forEach { character ->
                    val glyph = character.toString()
                    canvas.drawText(glyph, x, baseline, numeralPaint)
                    x += numeralPaint.measureText(glyph) + tracking
                }
            }
        }
        if (config.showDate || config.layout == ClockLayout.DATE_ONLY) {
            drawDate(canvas, config, text.date, top, colour)
        }
    }

    private fun lineWidth(line: String, size: Float): Float {
        val tracking = -size * .03f
        return line.sumOf { numeralPaint.measureText(it.toString()).toDouble() }.toFloat() +
            tracking * (line.length - 1).coerceAtLeast(0)
    }

    private fun drawDate(canvas: Canvas, config: ClockSettings, date: String, top: Float, colour: Int) {
        val w = canvas.width.toFloat()
        labelPaint.typeface = labelFace
        labelPaint.color = colour
        labelPaint.textSize = min(w * .025f, canvas.height * .06f)
        val measured = labelPaint.measureText(date)
        if (measured > w * .84f) labelPaint.textSize *= w * .84f / measured
        val proposed = if (config.layout == ClockLayout.DATE_ONLY) top else top - w * .035f
        val pad = min(w * .02f, canvas.height * .04f)
        val baseline = proposed.coerceIn(-labelPaint.fontMetrics.ascent + pad,
            canvas.height - labelPaint.fontMetrics.descent - pad)
        val x = when (config.alignment) {
            ClockAlignment.LEFT -> w * .08f
            ClockAlignment.CENTRE -> w * .5f
            ClockAlignment.RIGHT -> w * .92f
        }
        // StaticLayout applies bidi ordering to Arabic/Hebrew dates; Canvas.drawText does not.
        val layoutWidth = max(1, ceil(labelPaint.measureText(date)).toInt() + 1)
        val layout = StaticLayout.Builder.obtain(date, 0, date.length, labelPaint, layoutWidth)
            .setIncludePad(false).setMaxLines(1).setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR).build()
        val left = when (config.alignment) {
            ClockAlignment.LEFT -> x
            ClockAlignment.CENTRE -> x - layoutWidth / 2f
            ClockAlignment.RIGHT -> x - layoutWidth
        }
        val checkpoint = canvas.save()
        canvas.translate(left, baseline - layout.getLineBaseline(0))
        layout.draw(canvas)
        canvas.restoreToCount(checkpoint)
    }

    data class ArtPlacement(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = (right - left).coerceAtLeast(1f)
        val height: Float get() = (bottom - top).coerceAtLeast(1f)
    }

    companion object {
        val PAPER_EDGE = Color.rgb(236, 231, 221)
        val NIGHT = Color.rgb(13, 16, 24)
        val LAMPLIGHT = Color.rgb(200, 168, 123)

        private val linear = DoubleArray(256) {
            val srgb = it / 255.0
            if (srgb <= .04045) srgb / 12.92 else ((srgb + .055) / 1.055).pow(2.4)
        }

        private fun luminance(colour: Int): Double =
            .2126 * linear[Color.red(colour)] + .7152 * linear[Color.green(colour)] + .0722 * linear[Color.blue(colour)]
    }
}
