package com.orihon.yoru.core

import org.junit.Assert.*
import org.junit.Test

class ImagePlacementTest {
    @Test fun `matching 9 by 20 portrait fills without crop or distortion`() {
        val p = coverPlacement(1440, 3200, 1080, 2400)
        assertEquals(.75, p.scale, 1e-9)
        assertEquals(0.0, p.left, 1e-9)
        assertEquals(0.0, p.top, 1e-9)
        assertEquals(1080.0, p.width, 1e-9)
        assertEquals(2400.0, p.height, 1e-9)
    }

    @Test fun `wider viewport crops vertically with the same scale on both axes`() {
        val p = coverPlacement(1080, 2400, 1080, 1920)
        assertEquals(1.0, p.scale, 1e-9)
        assertEquals(-240.0, p.top, 1e-9)
        assertEquals(0.0, p.left, 1e-9)
        assertEquals(p.width / 1080, p.height / 2400, 1e-9)
    }

    @Test fun `narrower viewport crops horizontally without stretching`() {
        val p = coverPlacement(1080, 2400, 720, 2000)
        assertEquals(2000.0 / 2400, p.scale, 1e-9)
        assertEquals(-90.0, p.left, 1e-9)
        assertEquals(0.0, p.top, 1e-9)
    }

    @Test fun `focal point moves crop but clamps before revealing an empty edge`() {
        val top = coverPlacement(1080, 2400, 1080, 1920, focalY = 0.0)
        val bottom = coverPlacement(1080, 2400, 1080, 1920, focalY = 1.0)
        assertEquals(0.0, top.top, 1e-9)
        assertEquals(-480.0, bottom.top, 1e-9)
        assertEquals(1920.0, bottom.bottom, 1e-9)
    }

    @Test fun `portrait landscape square and unusual viewport dimensions all remain covered`() {
        for ((width, height) in listOf(1080 to 2340, 1440 to 3200, 2400 to 1080,
            720 to 720, 412 to 915, 1 to 1, 768 to 1536)) {
            for ((focalX, focalY) in listOf(.0 to .0, .5 to .5, 1.0 to 1.0, .2 to .8)) {
                val p = coverPlacement(1440, 3200, width, height, focalX, focalY)
                assertTrue(p.left <= 1e-9)
                assertTrue(p.top <= 1e-9)
                assertTrue(p.right + 1e-9 >= width)
                assertTrue(p.bottom + 1e-9 >= height)
                assertEquals(p.width / 1440, p.height / 3200, 1e-9)
            }
        }
    }

    @Test fun `large dimensions do not overflow integer arithmetic`() {
        val p = coverPlacement(Int.MAX_VALUE, Int.MAX_VALUE, 1080, 2400)
        assertTrue(p.scale.isFinite())
        assertEquals(2400.0, p.width, 1e-6)
        assertEquals(2400.0, p.height, 1e-6)
    }

    @Test fun `invalid dimensions and focal points fail before rendering`() {
        val invalid = listOf<() -> ImagePlacement>(
            { coverPlacement(0, 1, 1, 1) },
            { coverPlacement(1, -1, 1, 1) },
            { coverPlacement(1, 1, 0, 1) },
            { coverPlacement(1, 1, 1, -1) },
            { coverPlacement(1, 1, 1, 1, focalX = Double.NaN) },
            { coverPlacement(1, 1, 1, 1, focalY = Double.POSITIVE_INFINITY) },
            { coverPlacement(1, 1, 1, 1, focalX = -.1) },
            { coverPlacement(1, 1, 1, 1, focalY = 1.1) },
        )
        for (action in invalid) {
            try {
                action()
                fail("Invalid crop arguments were accepted")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
    }
}
