package com.orihon.yoru.data

import android.content.Context
import com.orihon.yoru.core.ClockAlignment
import com.orihon.yoru.core.ClockColour
import com.orihon.yoru.core.ClockDateFormat
import com.orihon.yoru.core.ClockFace
import com.orihon.yoru.core.ClockLayout
import com.orihon.yoru.core.ClockSettings
import com.orihon.yoru.core.HourFormat
import org.json.JSONObject

/**
 * Wallpaper clock preferences live apart from the checksummed rotation history so a clock
 * change can never disturb the daily selection ledger. Unknown or damaged values fall back
 * to the defaults field by field.
 */
internal class ClockStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("yoru-clock", Context.MODE_PRIVATE)

    fun read(): ClockSettings = runCatching {
        preferences.getString(KEY, null)?.let(ClockCodec::decode)
    }.getOrNull() ?: ClockSettings()

    fun write(value: ClockSettings): Boolean = preferences.edit().putString(KEY, ClockCodec.encode(value)).commit()

    private companion object { const val KEY = "clock" }
}

internal object ClockCodec {
    fun encode(value: ClockSettings): String {
        val clock = value.normalized()
        return JSONObject()
            .put("layout", clock.layout.name).put("face", clock.face.name)
            .put("alignment", clock.alignment.name).put("size", clock.sizeScale.toDouble())
            .put("vertical", clock.verticalFraction.toDouble()).put("showDate", clock.showDate)
            .put("dateFormat", clock.dateFormat.name).put("hourFormat", clock.hourFormat.name)
            .put("latinDigits", clock.latinDigits).put("colour", clock.colour.name)
            .toString()
    }

    fun decode(text: String): ClockSettings {
        val o = JSONObject(text)
        val defaults = ClockSettings()
        return ClockSettings(
            layout = o.enum("layout", defaults.layout),
            face = o.enum("face", defaults.face),
            alignment = o.enum("alignment", defaults.alignment),
            sizeScale = o.optDouble("size", defaults.sizeScale.toDouble()).toFloat(),
            verticalFraction = o.optDouble("vertical", defaults.verticalFraction.toDouble()).toFloat(),
            showDate = o.optBoolean("showDate", defaults.showDate),
            dateFormat = o.enum("dateFormat", defaults.dateFormat),
            hourFormat = o.enum("hourFormat", defaults.hourFormat),
            latinDigits = o.optBoolean("latinDigits", defaults.latinDigits),
            colour = o.enum("colour", defaults.colour),
        ).normalized()
    }

    private inline fun <reified T : Enum<T>> JSONObject.enum(name: String, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == optString(name) } ?: fallback
}
