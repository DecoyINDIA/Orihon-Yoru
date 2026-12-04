package com.orihon.yoru

/** Read-only dump formats verified against AOSP android-16.0.0_r3. */
internal object LiveSurfaceEvidence {
    data class Layer(val id: Int, val name: String, val parentId: Int?, val alive: Boolean)
    data class Frame(val desiredNs: Long, val actualNs: Long, val readyNs: Long)

    fun ownWallpaperLayer(raw: String): Layer? {
        val pattern = Regex("^RequestedLayerState\\{(.+?#(\\d+))((?: [^}]*)?)\\}$")
        val layers = raw.lineSequence().filter { it.isNotBlank() }.map { line ->
            val match = requireNotNull(pattern.matchEntire(line.trim())) { "Unknown SurfaceFlinger layer-list format" }
            val attributes = match.groupValues[3]
            Layer(match.groupValues[2].toInt(), match.groupValues[1],
                Regex("(?:^| )parentId=(\\d+)(?: |$)").find(attributes)?.groupValues?.get(1)?.toInt(),
                " !handle" !in attributes)
        }.toList()
        require(layers.isNotEmpty()) { "No OS surface-layer inventory was returned" }
        require(layers.map { it.id }.distinct().size == layers.size) { "Duplicate OS surface-layer identity" }
        val byId = layers.associateBy { it.id }
        fun belongsToYoru(layer: Layer): Boolean {
            var current: Layer? = layer
            val visited = mutableSetOf<Int>()
            while (current != null) {
                require(visited.add(current.id)) { "Cyclic OS surface ancestry" }
                if (!current.alive) return false
                if (current.name.substringBeforeLast('#') == "com.orihon.yoru.platform.YoruWallpaperService") return true
                current = current.parentId?.let { byId[it] }
            }
            return false
        }
        // A preview and an installed engine can briefly coexist. Their ambiguity
        // is pending, never proof that the displayed Home frame was presented.
        return layers.filter { it.alive && it.name.startsWith("Wallpaper BBQ wrapper#") && belongsToYoru(it) }
            .singleOrNull()
    }

    fun completedFrames(raw: String): List<Frame> {
        val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
        require(lines.isNotEmpty() && lines.first().toLongOrNull()?.let { it > 0 } == true) {
            "No recognized SurfaceFlinger refresh-period header"
        }
        return lines.drop(1).map { line ->
            val fields = line.trim().split(Regex("\\s+"))
            require(fields.size == 3) { "Unknown SurfaceFlinger frame record" }
            val values = fields.map { requireNotNull(it.toLongOrNull()) { "Invalid frame timestamp" } }
            Frame(values[0], values[1], values[2])
        }.filter { frame ->
            listOf(frame.desiredNs, frame.actualNs, frame.readyNs).all { it > 0 && it < Long.MAX_VALUE }
        }
    }
}
