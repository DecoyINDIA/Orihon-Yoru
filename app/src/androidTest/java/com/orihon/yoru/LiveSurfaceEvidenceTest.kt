package com.orihon.yoru

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parser fixtures only. Their success is not an Android presentation result. */
class LiveSurfaceEvidenceTest {
    @Test
    fun surfaceIdentityAndCompletedFrameGuardsRejectFalseEvidence() {
        val valid = """
            RequestedLayerState{com.orihon.yoru.platform.YoruWallpaperService#41 parentId=10}
            RequestedLayerState{Wallpaper Transform wrapper#42 parentId=41}
            RequestedLayerState{Wallpaper BBQ wrapper#43 parentId=42}
            RequestedLayerState{com.android.systemui.wallpapers.ImageWallpaper#51 parentId=10}
            RequestedLayerState{Wallpaper BBQ wrapper#52 parentId=51}
        """.trimIndent()
        assertEquals(43, LiveSurfaceEvidence.ownWallpaperLayer(valid)?.id)
        assertNull(LiveSurfaceEvidence.ownWallpaperLayer(valid.replace("parentId=42", "parentId=51")))
        assertNull(LiveSurfaceEvidence.ownWallpaperLayer(valid.replace("wrapper#43 parentId=42", "wrapper#43 parentId=42 !handle")))
        assertNull(LiveSurfaceEvidence.ownWallpaperLayer(valid + "\nRequestedLayerState{Wallpaper BBQ wrapper#44 parentId=41}"))
        for (invalid in listOf("Permission Denial", "", valid + "\n" + valid.lineSequence().first(),
                valid.replace("parentId=42", "parentId=43"))) {
            assertTrue("Unknown, duplicated or cyclic surface identity must fail closed",
                runCatching { LiveSurfaceEvidence.ownWallpaperLayer(invalid) }.isFailure)
        }
        val records = "16666666\n0 0 0\n100 200 150\n300 9223372036854775807 350\n400 -1 450\n"
        assertEquals(listOf(LiveSurfaceEvidence.Frame(100, 200, 150)), LiveSurfaceEvidence.completedFrames(records))
        assertTrue(LiveSurfaceEvidence.completedFrames("16666666\n").isEmpty())
        for (invalid in listOf("Permission Denial", "16666666\n100 200", "16666666\n100 bogus 150")) {
            assertTrue("Malformed timestamps must not establish presentation",
                runCatching { LiveSurfaceEvidence.completedFrames(invalid) }.isFailure)
        }
    }
}
