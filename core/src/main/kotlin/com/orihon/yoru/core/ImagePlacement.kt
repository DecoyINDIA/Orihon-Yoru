package com.orihon.yoru.core

import kotlin.math.max

/** Destination rectangle for drawing the entire source bitmap at one uniform scale. */
data class ImagePlacement(
    val scale: Double,
    val left: Double,
    val top: Double,
    val width: Double,
    val height: Double,
) {
    val right: Double get() = left + width
    val bottom: Double get() = top + height
}

/**
 * Cover a viewport without stretching. The normalized focal point is kept as close to the
 * viewport centre as its bounds allow. Draw the complete bitmap into the returned destination
 * rectangle and clip to the viewport. This preserves one scale factor on both axes.
 */
fun coverPlacement(
    sourceWidth: Int,
    sourceHeight: Int,
    targetWidth: Int,
    targetHeight: Int,
    focalX: Double = .5,
    focalY: Double = .5,
): ImagePlacement {
    require(sourceWidth > 0 && sourceHeight > 0 && targetWidth > 0 && targetHeight > 0) {
        "Image and viewport dimensions must be positive"
    }
    require(focalX.isFinite() && focalY.isFinite() && focalX in 0.0..1.0 && focalY in 0.0..1.0) {
        "Focal point must be a finite normalized coordinate"
    }
    val scale = max(targetWidth.toDouble() / sourceWidth, targetHeight.toDouble() / sourceHeight)
    val width = sourceWidth * scale
    val height = sourceHeight * scale
    // Tiny floating-point roundoff may make the nominally equal edge differ by an ulp.
    val left = (targetWidth / 2.0 - focalX * width).coerceIn((targetWidth - width).coerceAtMost(0.0), 0.0)
    val top = (targetHeight / 2.0 - focalY * height).coerceIn((targetHeight - height).coerceAtMost(0.0), 0.0)
    return ImagePlacement(scale, left, top, width, height)
}
