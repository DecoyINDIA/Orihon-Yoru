package com.orihon.yoru.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.orihon.yoru.R
import com.orihon.yoru.data.YoruScene
import com.orihon.yoru.platform.ArtworkLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Bounded decoded-image cache; values are not recycled while Compose may still draw them. */
private object ArtworkCache {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    @Synchronized fun get(key: String): Bitmap? = cache.get(key)
    @Synchronized fun put(key: String, bitmap: Bitmap) { cache.put(key, bitmap) }
}

private data class ImageResult(val bitmap: Bitmap? = null, val finished: Boolean = false)

@Composable
fun ArtworkImage(
    scene: YoruScene,
    modifier: Modifier = Modifier,
    thumbnail: Boolean = false,
    contentDescription: String? = scene.title,
) {
    val context = LocalContext.current.applicationContext
    val loader = remember(context) { ArtworkLoader(context) }
    val cacheKey = "${scene.id}:${scene.sha256}:${if (thumbnail) scene.thumbnail else scene.wallpaper}:$thumbnail"
    // A scene change must not briefly display the previous bitmap under a new
    // title or accessibility label while the next decode is pending.
    val result by key(cacheKey) {
        produceState(ImageResult()) {
            value = withContext(Dispatchers.IO) {
                val bitmap = ArtworkCache.get(cacheKey) ?: runCatching {
                    if (thumbnail) loader.thumbnail(scene) else loader.decodeWallpaper(scene, 1080, 2400)
                }.getOrNull()?.also { ArtworkCache.put(cacheKey, it) }
                ImageResult(bitmap, finished = true)
            }
        }
    }
    Box(modifier.background(PaperShadow), contentAlignment = Alignment.Center) {
        result.bitmap?.let { bitmap ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        } ?: if (result.finished) {
            Text(stringResource(R.string.artwork_load_error), color = QuietText,
                style = MaterialTheme.typography.bodySmall)
        } else {
            Text(stringResource(R.string.artwork_loading), color = QuietText,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
