package com.orihon.yoru.platform

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import com.orihon.yoru.data.WallpaperTarget

data class WallpaperSnapshot(val homeId: Int, val lockId: Int)

/** Known refusal before setBitmap starts; no wallpaper or annual history was changed. */
class WallpaperPreflightException(message: String) : IllegalStateException(message)

object WallpaperActions {
    fun requireCanApply(context: Context): WallpaperManager = WallpaperManager.getInstance(context).also { manager ->
        if (!manager.isWallpaperSupported || !manager.isSetWallpaperAllowed) {
            throw WallpaperPreflightException("Wallpaper changes are unavailable on this phone.")
        }
    }

    fun livePickerIntent(context: Context): Intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
        .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(context, YoruWallpaperService::class.java))

    fun isOurLiveWallpaper(context: Context): Boolean = runCatching {
        WallpaperManager.getInstance(context).wallpaperInfo?.component == ComponentName(context, YoruWallpaperService::class.java)
    }.getOrDefault(false)

    /** Blocking platform operation; callers serialize and run it away from the UI thread. */
    fun apply(context: Context, image: Bitmap, target: WallpaperTarget): WallpaperSnapshot {
        val manager = requireCanApply(context)
        val flags = when (target) {
            WallpaperTarget.HOME -> WallpaperManager.FLAG_SYSTEM
            WallpaperTarget.LOCK -> WallpaperManager.FLAG_LOCK
            WallpaperTarget.BOTH -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
        }
        check(manager.setBitmap(image, null, false, flags) > 0) { "Android did not accept the wallpaper" }
        return snapshot(context).also {
            check(target != WallpaperTarget.LOCK || it.lockId > 0) {
                "This phone did not confirm an independent lock-screen wallpaper."
            }
        }
    }

    /** getWallpaperId observes metadata only; it does not read wallpaper pixels or need storage access. */
    fun snapshot(context: Context): WallpaperSnapshot = WallpaperManager.getInstance(context).let { manager ->
        WallpaperSnapshot(manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM), manager.getWallpaperId(WallpaperManager.FLAG_LOCK))
    }

    fun stillOwns(context: Context, expected: Map<String, Int>): Boolean {
        if (expected.isEmpty()) return false
        val manager = WallpaperManager.getInstance(context)
        return expected.all { (surface, id) ->
            manager.getWallpaperId(if (surface == "home") WallpaperManager.FLAG_SYSTEM else WallpaperManager.FLAG_LOCK) == id
        }
    }
}
