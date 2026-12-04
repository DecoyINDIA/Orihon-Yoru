package com.orihon.yoru.platform

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import com.orihon.yoru.data.WallpaperSurface
import com.orihon.yoru.data.WallpaperTarget
import com.orihon.yoru.data.lockInheritsLiveHome

data class WallpaperSnapshot(val homeId: Int, val lockId: Int)

internal data class WallpaperObservation(
    val ids: WallpaperSnapshot,
    val liveSurfaces: Set<WallpaperSurface>,
    val sharedLiveEngine: Boolean,
    val unverifiedSurfaces: Set<WallpaperSurface> = emptySet(),
    val unsupportedLiveSurfaces: Set<WallpaperSurface> = emptySet(),
)

/** Known refusal before setBitmap starts; no wallpaper or annual history was changed. */
class WallpaperPreflightException(message: String) : IllegalStateException(message)

object WallpaperActions {
    /** Earlier Android versions may redact even our own component without broad package access. */
    val supportsLiveRotation: Boolean get() = Build.VERSION.SDK_INT >= 34

    fun requireCanApply(context: Context): WallpaperManager = WallpaperManager.getInstance(context).also { manager ->
        if (!manager.isWallpaperSupported || !manager.isSetWallpaperAllowed) {
            throw WallpaperPreflightException("Wallpaper changes are unavailable on this phone.")
        }
    }

    fun livePickerIntent(context: Context): Intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
        .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(context, YoruWallpaperService::class.java))

    /** Observe only component/ID metadata. A failed observation must not authorize a static overwrite. */
    internal fun observe(context: Context): WallpaperObservation {
        val manager = WallpaperManager.getInstance(context)
        val ours = ComponentName(context, YoruWallpaperService::class.java)
        val ids = snapshot(context)
        val homeComponent = try { manager.wallpaperInfo?.component } catch (denied: SecurityException) {
            if (supportsLiveRotation) throw denied else null
        }
        val home = homeComponent == ours
        val lockComponent = if (Build.VERSION.SDK_INT >= 34)
            manager.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.component else null
        val independentLock = lockComponent == ours
        // A negative ID denotes an absent independent Lock record. Zero can be
        // a separate default static Lock and must not be treated as shared.
        // getWallpaperInfo(FLAG_LOCK) can be null for a shared engine, even on API34+.
        val shared = lockInheritsLiveHome(home, ids.lockId, lockComponent != null && lockComponent != ours)
        val unverified = if (supportsLiveRotation) emptySet() else buildSet {
            if (homeComponent == null) add(WallpaperSurface.HOME)
            // The legacy API cannot identify an independent live Lock component.
            if (!shared) add(WallpaperSurface.LOCK)
        }
        val unsupportedLive = if (!supportsLiveRotation && homeComponent != null) buildSet {
            add(WallpaperSurface.HOME)
            if (ids.lockId < 0) add(WallpaperSurface.LOCK)
        } else emptySet()
        return WallpaperObservation(ids, buildSet {
            if (home) add(WallpaperSurface.HOME)
            if (independentLock || shared) add(WallpaperSurface.LOCK)
        }, shared, unverified, unsupportedLive)
    }

    internal fun engineSurfaces(observation: WallpaperObservation, flags: Int?): Set<WallpaperSurface> {
        if (flags != null) {
            if (flags == 0 || flags and (WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK).inv() != 0) return emptySet()
            val surfaces = buildSet {
                if (flags and WallpaperManager.FLAG_SYSTEM != 0) add(WallpaperSurface.HOME)
                if (flags and WallpaperManager.FLAG_LOCK != 0) add(WallpaperSurface.LOCK)
            }
            return surfaces.takeIf { observation.liveSurfaces.containsAll(it) }.orEmpty()
        }
        // Before API34 Android exposes neither independent lock live components nor
        // engine destination flags. Infer only the home engine and its inherited lock.
        if (WallpaperSurface.HOME !in observation.liveSurfaces) return emptySet()
        return if (observation.sharedLiveEngine) WallpaperSurface.entries.toSet() else setOf(WallpaperSurface.HOME)
    }

    /** Blocking platform operation; callers serialize and run it away from the UI thread. */
    fun apply(context: Context, image: Bitmap, target: WallpaperTarget): WallpaperSnapshot {
        val manager = requireCanApply(context)
        val flags = when (target) {
            WallpaperTarget.HOME -> WallpaperManager.FLAG_SYSTEM
            WallpaperTarget.LOCK -> WallpaperManager.FLAG_LOCK
            WallpaperTarget.BOTH -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
        }
        val appliedId = manager.setBitmap(image, null, false, flags)
        check(appliedId > 0) { "Android did not accept the wallpaper" }
        return snapshot(context).also {
            check(if (target == WallpaperTarget.LOCK) it.lockId == appliedId else it.homeId == appliedId) {
                "Wallpaper ownership changed before Android's accepted image could be confirmed."
            }
            check(target != WallpaperTarget.BOTH || it.lockId < 0 || it.lockId == appliedId) {
                "Android did not confirm the accepted image on both wallpaper surfaces."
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
