package com.orihon.yoru

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.takeScreenshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.orihon.yoru.data.YoruRepository
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Navigation regression checks against the app's actual installed artwork. */
@RunWith(AndroidJUnit4::class)
class YoruGalleryNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val repository: YoruRepository
        get() = (context.applicationContext as YoruApplication).repository

    @Test
    fun fullScreenRestoresStateAndReturnsToDetails() {
        enterYoru()
        compose.onNodeWithTag("tonight_artwork").performScrollTo().performClick()
        compose.onNodeWithTag("detail_fullscreen").assertIsDisplayed().performClick()
        compose.onNodeWithTag("fullscreen_artwork").assertIsDisplayed()
        compose.onNodeWithTag("fullscreen_close").assertIsDisplayed()
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText(context.getString(R.string.artwork_loading), useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        }
        assertTrue("Full-screen artwork must decode", compose.onAllNodesWithText(
            context.getString(R.string.artwork_load_error), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())

        compose.onNodeWithTag("fullscreen_image").performClick()
        assertTrue("Tapping the artwork hides its controls", compose.onAllNodesWithTag("fullscreen_close")
            .fetchSemanticsNodes().isEmpty())
        capture("13-fullscreen-artwork")
        compose.activityRule.scenario.recreate()
        compose.waitUntil(20_000) { hasTag("fullscreen_artwork") }
        compose.onNodeWithTag("fullscreen_image").performClick()
        compose.onNodeWithTag("fullscreen_close").assertIsDisplayed().performClick()
        compose.onNodeWithTag("scene_detail").assertIsDisplayed()
        compose.onNodeWithTag("detail_apply").assertIsDisplayed()
    }

    @Test
    fun collectionFiltersSurviveTabsAndResetEmptyResults() {
        enterYoru()
        compose.onNodeWithTag("nav_collection").performClick()
        val query = "__no_artwork_matches_this_search__"
        compose.onNodeWithTag("collection_search").performTextReplacement(query)
        compose.onNodeWithTag("collection_saved_filter").performClick()
        compose.onNodeWithTag("nav_tonight").performClick()
        compose.onNodeWithTag("nav_collection").performClick()
        compose.onNodeWithTag("collection_search").assertTextContains(query)
        compose.onNodeWithTag("collection_saved_filter").assertIsSelected()
        compose.onNodeWithTag("collection_count").assertTextEquals(context.getString(
            R.string.collection_filtered_count, 0, repository.state.value.scenes.count { it.available }))
        compose.onNodeWithTag("collection_reset").performScrollTo().performClick()
        assertEquals("Reset clears the search", "", compose.onNodeWithTag("collection_search")
            .fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        val firstScene = repository.state.value.scenes.first { it.available }
        compose.onNodeWithTag("scene_${firstScene.id}").assertIsDisplayed()
        capture("14-collection-restored")
    }

    private fun enterYoru() {
        compose.waitUntil(20_000) { !repository.state.value.loading }
        assertFalse("Production catalogue and saved state must load", repository.state.value.stateCorrupt)
        assertTrue("Test requires real installed artwork", repository.state.value.scenes.any { it.available })
        compose.waitUntil(20_000) { hasTag("welcome_enter") || hasTag("nav_tonight") }
        if (hasTag("welcome_enter")) {
            // Whichever class consumes Welcome must verify first-launch consent.
            compose.onNodeWithContentDescription(context.getString(R.string.welcome_rotation)).assertIsOff()
            if (Build.VERSION.SDK_INT < 34) {
                compose.onNodeWithContentDescription(context.getString(R.string.welcome_rotation)).assertIsNotEnabled()
                compose.onNodeWithText(context.getString(R.string.welcome_static_setup)).assertIsDisplayed()
            }
            compose.onNodeWithTag("welcome_enter").performScrollTo().performClick()
        }
        compose.waitUntil(20_000) { hasTag("nav_tonight") }
        compose.onNodeWithTag("nav_tonight").performClick()
    }

    private fun hasTag(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun capture(name: String) {
        compose.waitForIdle()
        val directory = File(context.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        val imageFile = File(directory, "$name.png")
        val bitmap = takeScreenshot()
        try {
            imageFile.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        val checksum = MessageDigest.getInstance("SHA-256").digest(imageFile.readBytes())
            .joinToString("") { "%02x".format(it) }
        File(directory, "$name.json").writeText(JSONObject()
            .put("capture", "actual instrumented-device display")
            .put("sha256", checksum)
            .put("version", BuildConfig.VERSION_NAME)
            .put("availableArtworkCount", repository.state.value.scenes.count { it.available })
            .put("screenWidth", context.resources.displayMetrics.widthPixels)
            .put("screenHeight", context.resources.displayMetrics.heightPixels)
            .toString(2))
    }
}
