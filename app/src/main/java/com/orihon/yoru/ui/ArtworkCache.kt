package com.orihon.yoru.ui

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.util.LruCache

/**
 * UI-only cache. The live wallpaper keeps its own single frame independently.
 * Eviction drops references; it never recycles a bitmap Compose may still draw.
 */
internal object ArtworkCache {
    internal const val MAX_BYTES = 16 * 1024 * 1024
    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private var uiVisible = false

    @Synchronized fun get(key: String): Bitmap? = cache.get(key)

    @Synchronized fun put(key: String, bitmap: Bitmap) {
        // A blocking decode may finish after its Activity stops. Do not let that
        // late result refill a cache which was just released in the background.
        if (uiVisible && !bitmap.isRecycled) cache.put(key, bitmap)
    }

    @Synchronized fun setUiVisible(visible: Boolean) {
        uiVisible = visible
        if (!visible) cache.evictAll()
    }

    @Synchronized fun trimMemory(level: Int) {
        // RUNNING_LOW and RUNNING_CRITICAL are numerically below UI_HIDDEN.
        // A visible gallery must still release cached ownership when Android is
        // short of memory; active Compose painters retain their own safe references.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) cache.evictAll()
    }

    /** Byte ownership is observable without forcing GC or retaining additional bitmaps. */
    @Synchronized fun snapshot() = Snapshot(cache.size(), cache.snapshot().size, uiVisible)

    data class Snapshot(val bytes: Int, val entries: Int, val acceptingWrites: Boolean)
}
