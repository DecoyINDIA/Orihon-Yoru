package com.orihon.yoru.ui

import android.graphics.Bitmap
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.orihon.yoru.R
import com.orihon.yoru.data.YoruScene
import com.orihon.yoru.platform.ArtworkLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

private data class ImageResult(val bitmap: Bitmap? = null, val finished: Boolean = false)

@Composable
fun ArtworkImage(
    scene: YoruScene,
    modifier: Modifier = Modifier,
    thumbnail: Boolean = false,
    contentDescription: String? = scene.title,
) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val loader = remember(context) { ArtworkLoader(context) }
    val cacheKey = "${scene.id}:${scene.sha256}:${if (thumbnail) scene.thumbnail else scene.wallpaper}:$thumbnail"
    // A scene change must not briefly display the previous bitmap under a new
    // title or accessibility label while the next decode is pending.
    val result by key(cacheKey, lifecycle) {
        produceState(ImageResult()) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    value = withContext(Dispatchers.IO) {
                        val bitmap = ArtworkCache.get(cacheKey) ?: runCatching {
                            if (thumbnail) loader.thumbnail(scene) else loader.decodeWallpaper(scene, 1080, 2400)
                        }.getOrNull()?.also { ArtworkCache.put(cacheKey, it) }
                        ImageResult(bitmap, finished = true)
                    }
                    awaitCancellation()
                } finally {
                    // A stopped Activity can remain alive beside the wallpaper
                    // service. Drop this state reference without recycling pixels
                    // that Compose's last rendered painter may still hold.
                    value = ImageResult()
                }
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
