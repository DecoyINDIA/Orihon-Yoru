package com.orihon.yoru.data

import android.content.Context
import com.orihon.yoru.core.RotationEngine
import org.json.JSONObject

internal fun readCatalogue(context: Context): List<YoruScene> {
    val text = context.assets.open("catalogue.json").bufferedReader().use { it.readText() }
    return parseCatalogue(text)
}

internal fun parseCatalogue(text: String): List<YoruScene> {
    val root = JSONObject(text)
    val version = root.strictInt("schema_version")
    require(version in 1..2) { "Unsupported artwork catalogue" }
    if (version == 2) require(root.strictInt("expected_artworks") == RotationEngine.COLLECTION_SIZE) {
        "Unexpected collection target"
    }
    val array = root.getJSONArray("scenes")
    val scenes = (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        val id = item.strictInt("id")
        require(id in 1..RotationEngine.COLLECTION_SIZE) { "Invalid artwork identity" }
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
        val scene = YoruScene(id, item.strictInt("category_id"), item.getString("title"),
            item.getString("category"), item.getString("subject"), item.getString("setting"),
            false, wallpaper, thumbnail, focalX, focalY, sha)
        require(scene.title.isNotBlank() && scene.category.isNotBlank())
        require(scene.categoryId > 0) { "Invalid artwork category" }
        scene
    }.sortedBy { it.id }
    require(scenes.map { it.id }.toSet().size == scenes.size) { "Duplicate artwork identities" }
    require(scenes.size <= RotationEngine.COLLECTION_SIZE) { "Catalogue exceeds collection target" }
    return scenes
}

private fun JSONObject.strictInt(key: String): Int {
    val value = get(key)
    require(value is Int) { "Invalid integer: $key" }
    return value
}
