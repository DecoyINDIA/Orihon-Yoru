package com.orihon.yoru.data

import android.content.Context
import org.json.JSONObject

internal fun readCatalogue(context: Context): List<YoruScene> {
    val root = context.assets.open("catalogue.json").bufferedReader().use { JSONObject(it.readText()) }
    require(root.getInt("schema_version") == 1) { "Unsupported artwork catalogue" }
    val array = root.getJSONArray("scenes")
    val scenes = (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        val id = item.getInt("id")
        val wallpaper = if (item.isNull("wallpaper")) null else item.getString("wallpaper")
        val thumbnail = if (item.isNull("thumbnail")) null else item.getString("thumbnail")
        val sha = if (item.isNull("sha256")) null else item.getString("sha256")
        require((wallpaper == null) == (thumbnail == null) && (wallpaper == null) == (sha == null)) {
            "Incomplete packaged artwork entry $id"
        }
        if (wallpaper != null) {
            val identity = id.toString().padStart(3, '0')
            require(wallpaper == "wallpapers/$identity.webp" && thumbnail == "thumbnails/$identity.webp") {
                "Unexpected artwork asset path"
            }
            require(sha!!.matches(Regex("[0-9a-f]{64}"))) { "Invalid artwork integrity record" }
        }
        val focalX = item.optDouble("focal_x", .5)
        val focalY = item.optDouble("focal_y", .65)
        require(focalX.isFinite() && focalY.isFinite() && focalX in 0.0..1.0 && focalY in 0.0..1.0)
        val scene = YoruScene(id, item.getInt("category_id"), item.getString("title"),
            item.getString("category"), item.getString("subject"), item.getString("setting"),
            item.getBoolean("leap_day_only"), wallpaper, thumbnail, focalX, focalY, sha)
        require(scene.title.isNotBlank() && scene.category.isNotBlank())
        require(scene.leapDayOnly == (id == 366)) { "Leap-day scene identity changed" }
        scene
    }.sortedBy { it.id }
    require(scenes.size == 366 && scenes.map { it.id }.toSet() == (1..366).toSet()) {
        "Catalogue must contain all 366 scene identities"
    }
    require(scenes.groupBy { it.categoryId }.keys == (1..61).toSet() &&
        scenes.groupBy { it.categoryId }.values.all { it.size == 6 }) { "Catalogue category counts changed" }
    return scenes
}
