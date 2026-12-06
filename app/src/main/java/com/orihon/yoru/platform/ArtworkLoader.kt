package com.orihon.yoru.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.orihon.yoru.core.coverPlacement
import com.orihon.yoru.data.YoruScene
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Blocking image I/O: call on a renderer thread or Dispatchers.IO, never the UI thread. */
class ArtworkLoader(context: Context) {
    private val assets = context.applicationContext.assets
    private val verified = ConcurrentHashMap.newKeySet<String>()

    fun thumbnail(scene: YoruScene): Bitmap? = scene.thumbnail?.let { path ->
        runCatching { decode(path, 360, 800) }.getOrNull()
    }

    fun loadThumbnail(scene: YoruScene): Bitmap? = thumbnail(scene)

    fun decodeWallpaper(scene: YoruScene, width: Int, height: Int): Bitmap {
        require(scene.available) { "This scene has not been installed" }
        val path = requireNotNull(scene.wallpaper)
        val signature = "$path:${scene.sha256}"
        if (signature !in verified) {
            val digest = MessageDigest.getInstance("SHA-256")
            assets.open(path).use { stream ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= 64L * 1024 * 1024) { "Artwork file exceeds the decode budget" }
                    digest.update(buffer, 0, read)
                }
            }
            require(digest.digest().joinToString("") { "%02x".format(it) } == scene.sha256) {
                "Artwork integrity check failed"
            }
            verified += signature
        }
        return decode(path, width, height)
    }

    fun render(scene: YoruScene?, width: Int, height: Int): Bitmap {
        require(width in 1..2160 && height in 1..4800 && width.toLong() * height <= 10_368_000) {
            "Wallpaper surface exceeds the render budget"
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { result ->
            val canvas = Canvas(result)
            canvas.drawColor(Color.rgb(11, 13, 19))
            if (scene != null) {
                try {
                    decodeWallpaper(scene, width, height).useBitmap { image -> draw(canvas, image, scene) }
                } catch (failure: Throwable) {
                    result.recycle()
                    throw failure
                }
            }
        }
    }

    fun draw(canvas: Canvas, image: Bitmap, scene: YoruScene) {
        val placement = placement(image, canvas.width, canvas.height, scene)
        canvas.drawBitmap(image, null, RectF(placement.left, placement.top, placement.right, placement.bottom),
            Paint(Paint.FILTER_BITMAP_FLAG))
    }

    /** The cover destination of [image] in a [width] by [height] canvas. */
    fun placement(image: Bitmap, width: Int, height: Int, scene: YoruScene): ClockPainter.ArtPlacement {
        val placement = coverPlacement(image.width, image.height, width, height, scene.focalX, scene.focalY)
        return ClockPainter.ArtPlacement(placement.left.toFloat(), placement.top.toFloat(),
            placement.right.toFloat(), placement.bottom.toFloat())
    }

    private fun decode(path: String, width: Int, height: Int): Bitmap {
        require(width > 0 && height > 0)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth in 1..16384 && bounds.outHeight in 1..16384 &&
            bounds.outWidth.toLong() * bounds.outHeight <= 100_000_000) { "Invalid artwork dimensions" }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) sample *= 2
        while (bounds.outWidth.toLong() * bounds.outHeight / (sample.toLong() * sample) > 20_000_000) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return assets.open(path).use { BitmapFactory.decodeStream(it, null, options) }
            ?: error("Artwork could not be decoded")
    }

    private inline fun <T> Bitmap.useBitmap(block: (Bitmap) -> T): T = try { block(this) } finally { recycle() }
}
