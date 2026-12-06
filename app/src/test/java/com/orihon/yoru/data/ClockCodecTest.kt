package com.orihon.yoru.data

import android.app.Application
import com.orihon.yoru.core.ClockAlignment
import com.orihon.yoru.core.ClockColour
import com.orihon.yoru.core.ClockFace
import com.orihon.yoru.core.ClockLayout
import com.orihon.yoru.core.ClockSettings
import com.orihon.yoru.core.HourFormat
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE, application = Application::class)
class ClockCodecTest {
    @Test fun everyFieldRoundTrips() {
        val clock = ClockSettings(
            layout = ClockLayout.STACKED, face = ClockFace.IBM_PLEX_MONO, alignment = ClockAlignment.RIGHT,
            sizeScale = 1.2f, verticalFraction = .3f, showDate = false, hourFormat = HourFormat.H24,
            latinDigits = true, colour = ClockColour.LAMPLIGHT,
        )
        assertEquals(clock, ClockCodec.decode(ClockCodec.encode(clock)))
    }

    @Test fun unknownOrDamagedFieldsFallBackIndividually() {
        val restored = ClockCodec.decode("""{"layout":"SPIRAL","face":"DOTO","size":40,"vertical":"x"}""")
        assertEquals(ClockLayout.INLINE, restored.layout)
        assertEquals(ClockFace.DOTO, restored.face)
        assertEquals(ClockSettings.MAX_SIZE, restored.sizeScale, 0f)
        assertEquals(ClockSettings().verticalFraction, restored.verticalFraction, 0f)
    }
}
