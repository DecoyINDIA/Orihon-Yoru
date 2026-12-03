package com.orihon.yoru.data

/**
 * Preserve ownership of an inherited lock image when Android moves the previous home image
 * to an independent lock surface during a HOME-only change. Only the already-recorded home
 * ID proves that transition; an unrelated lock ID must remain an external change.
 */
internal fun updateWallpaperOwnership(
    previous: Map<String, Int>,
    target: WallpaperTarget,
    homeId: Int,
    lockId: Int,
): Map<String, Int> = previous.toMutableMap().apply {
    if (target == WallpaperTarget.HOME && (previous["lock"] ?: 0) < 0 &&
        lockId > 0 && previous["home"] == lockId) {
        put("lock", lockId)
    }
    if (target != WallpaperTarget.LOCK) put("home", homeId)
    if (target != WallpaperTarget.HOME) {
        put("lock", lockId)
        if (lockId < 0) put("home", homeId)
    }
}.toMap()
