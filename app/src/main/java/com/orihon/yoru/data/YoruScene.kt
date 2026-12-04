package com.orihon.yoru.data

data class YoruScene(
    val id: Int,
    val categoryId: Int,
    val title: String,
    val category: String,
    val subject: String,
    val setting: String,
    val leapDayOnly: Boolean,
    val wallpaper: String?,
    val thumbnail: String?,
    val focalX: Double = .5,
    val focalY: Double = .65,
    val sha256: String? = null,
) {
    val available: Boolean get() = wallpaper != null && thumbnail != null && sha256 != null
}

enum class WallpaperTarget { HOME, LOCK, BOTH }

data class AppState(
    val scenes: List<YoruScene> = emptyList(),
    val currentScene: YoruScene? = null,
    val favorites: Set<Int> = emptySet(),
    val autoRotation: Boolean = false,
    val target: WallpaperTarget = WallpaperTarget.HOME,
    val welcomed: Boolean = false,
    val lastError: String? = null,
    val stateCorrupt: Boolean = false,
    val loading: Boolean = true,
    val currentIsManual: Boolean = false,
    /** A dated explicit Today request still awaits a confirmed live presentation. */
    val liveApplyPending: Boolean = false,
)
