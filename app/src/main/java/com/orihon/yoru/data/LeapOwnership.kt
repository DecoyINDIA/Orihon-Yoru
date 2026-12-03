package com.orihon.yoru.data

/**
 * Track exclusive static art independently on home and lock. An inherited lock surface also
 * records the home ID it depends on. Replacing one surface cannot forget the other surface.
 */
internal fun updateLeapOwnership(
    previous: Map<String, Int>,
    appliedSceneId: Int?,
    target: WallpaperTarget,
    homeId: Int,
    lockId: Int,
): Map<String, Int> {
    val result = previous.toMutableMap()
    // Android may preserve the previous shared home bitmap as an independent lock wallpaper
    // when only HOME is replaced. Its wallpaper ID is retained during that migration.
    if ((result["lock"] ?: 0) < 0 && lockId >= 0 && result["lock_home"] == lockId) {
        result["lock"] = lockId
        result.remove("lock_home")
    }
    if (result["home"] != homeId) result.remove("home")
    if (result["lock"] != lockId || (lockId < 0 && result["lock_home"] != homeId)) {
        result.remove("lock")
        result.remove("lock_home")
    }
    if (target != WallpaperTarget.LOCK) result.remove("home")
    if (target != WallpaperTarget.HOME || lockId < 0) {
        result.remove("lock")
        result.remove("lock_home")
    }
    if (appliedSceneId == 366) {
        if (target != WallpaperTarget.LOCK) result["home"] = homeId
        if (target != WallpaperTarget.HOME || lockId < 0) {
            // A negative lock ID follows home. An OEM returning no independent lock after
            // a LOCK-only set cannot prove it installed leap art over a regular home.
            if (lockId >= 0 || result["home"] == homeId) {
                result["lock"] = lockId
                if (lockId < 0) result["lock_home"] = homeId
            }
        }
    }
    return result.toMap()
}

internal fun leapSurfaceStillOwned(records: Map<String, Int>, surface: String, homeId: Int, lockId: Int): Boolean = when (surface) {
    "home" -> records["home"] == homeId
    "lock" -> (records["lock"] == lockId && (lockId >= 0 || records["lock_home"] == homeId)) ||
        ((records["lock"] ?: 0) < 0 && lockId >= 0 && records["lock_home"] == lockId)
    else -> false
}
