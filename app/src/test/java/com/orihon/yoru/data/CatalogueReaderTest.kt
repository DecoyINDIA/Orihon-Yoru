package com.orihon.yoru.data

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE, application = Application::class)
class CatalogueReaderTest {
    @Test fun incompleteCollectionContainsOnlyItsRealEntriesWithoutInventingTheOther724() {
        val ids = listOf(1, 13, 37, 61, 67, 259)
        val actual = parseCatalogue(catalogue(ids).toString())
        assertEquals(ids, actual.map { it.id })
        assertTrue(actual.all { it.available })
        assertEquals(6, actual.size)
    }

    @Test fun full730AndNonContiguousCategoriesRemainAccessible() {
        val actual = parseCatalogue(catalogue((1..730).toList()).toString())
        assertEquals((1..730).toList(), actual.map { it.id })
        assertTrue(actual.all { it.available && !it.leapDayOnly })
    }

    @Test fun legacyLeapMetadataDoesNotRestrictTheArtworkAfterMigration() {
        val input = catalogue(listOf(366)).put("schema_version", 1)
        input.getJSONArray("scenes").getJSONObject(0).put("leap_day_only", true)
        assertFalse(parseCatalogue(input.toString()).single().leapDayOnly)
    }

    @Test fun duplicateOutOfRangeOrMismatchedAssetPathsAreRejected() {
        rejected { parseCatalogue(catalogue(listOf(13, 13)).toString()) }
        rejected { parseCatalogue(catalogue(listOf(731)).toString()) }
        val broken = catalogue(listOf(730))
        broken.getJSONArray("scenes").getJSONObject(0).put("wallpaper", "wallpapers/013.webp")
        rejected { parseCatalogue(broken.toString()) }
    }

    @Test fun incompleteIntegrityAndInvalidFocalCoordinatesAreRejected() {
        val broken = catalogue(listOf(730))
        broken.getJSONArray("scenes").getJSONObject(0).put("sha256", JSONObject.NULL)
        rejected { parseCatalogue(broken.toString()) }
        val focal = catalogue(listOf(730))
        focal.getJSONArray("scenes").getJSONObject(0).put("focal_y", 1.2)
        rejected { parseCatalogue(focal.toString()) }
    }

    @Test fun wrongTargetOrFutureSchemaIsRejected() {
        rejected { parseCatalogue(catalogue(listOf(13)).put("expected_artworks", 366).toString()) }
        rejected { parseCatalogue(catalogue(listOf(13)).put("schema_version", 3).toString()) }
    }

    private fun catalogue(ids: List<Int>): JSONObject = JSONObject().put("schema_version", 2)
        .put("expected_artworks", 730).put("scenes", JSONArray(ids.map { id ->
            val identity = id.toString().padStart(3, '0')
            JSONObject().put("id", id).put("category_id", if (id % 2 == 0) 71 else 2)
                .put("title", "Artwork $id").put("category", "Paper night")
                .put("subject", "Original paper composition").put("setting", "After dark")
                .put("leap_day_only", false).put("wallpaper", "wallpapers/$identity.webp")
                .put("thumbnail", "thumbnails/$identity.webp").put("sha256", "a".repeat(64))
                .put("focal_x", .5).put("focal_y", .65)
        }))

    private fun rejected(action: () -> Unit) {
        try {
            action()
            fail("Malformed catalogue was accepted")
        } catch (_: Exception) {
            // Corrupted metadata must not make unverified artwork available.
        }
    }
}
