package com.temoogin.temo

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The routing behind «فيديوهات مشابهة», checked against the source table the app ships.
 * This is the part a render cannot show and no device is needed for: which category a
 * link lands in, and which sites that category is allowed to ask.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SimilarRoutingTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun adultLinksLandInTheAdultBranch() {
        for (link in listOf(
            "https://www.pornhub.com/view_video.php?viewkey=abc",
            "https://www.xvideos.com/video12345/title",
            "https://xhamster.com/videos/1234567",
            "https://www.eporner.com/video-abc/title/",
            "https://spankbang.com/abc/video/title"
        )) {
            assertEquals(link, SimilarCategory.ADULT, SimilarSources.classify(context, link, "", ""))
        }
    }

    @Test
    fun adultBranchAsksAdultSitesOnly() {
        val adult = SimilarSources.forCategory(context, SimilarCategory.ADULT)
        assertTrue("the adult branch has no sources at all", adult.isNotEmpty())
        assertTrue("the adult branch holds a non-adult row", adult.all { it.category == SimilarCategory.ADULT })
        val ids = adult.map { it.id.lowercase() }
        for (general in listOf("youtubesearch", "dailymotion", "odysee", "peertube", "bilibili")) {
            assertFalse("adult branch reaches $general", ids.any { it.contains(general) })
        }
    }

    @Test
    fun generalLinksStillLandInTheVideoBranch() {
        assertEquals(SimilarCategory.VIDEO,
            SimilarSources.classify(context, "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "Rick Astley", "Never Gonna Give You Up"))
        assertEquals(SimilarCategory.VIDEO,
            SimilarSources.classify(context, "https://www.dailymotion.com/video/x8j1k2l", "", ""))
        val video = SimilarSources.forCategory(context, SimilarCategory.VIDEO)
        val ids = video.map { it.id.lowercase() }
        assertTrue("the general branch lost youtube search", ids.any { it.contains("youtubesearch") })
        assertTrue("the general branch lost dailymotion", ids.any { it.contains("dailymotion") })
    }

    @Test
    fun engineKeyDecidesBeforeTheHostDoes() {
        assertEquals(SimilarCategory.ADULT,
            SimilarSources.classify(context, "https://example.com/v/1", "", "", "PornHubPagedVideoList"))
    }

    @Test
    fun aMarkerInsideAnInnocentLabelIsNotEnough() {
        // The tightening in 1.1.37: a short marker must be the whole host label.
        assertEquals(SimilarCategory.VIDEO,
            SimilarSources.classify(context, "https://xxxl.com/v/1", "", ""))
        assertEquals(SimilarCategory.VIDEO,
            SimilarSources.classify(context, "https://www.sexuality.org/v/1", "", ""))
        assertEquals(SimilarCategory.ADULT,
            SimilarSources.classify(context, "https://xxx.com/v/1", "", ""))
        assertEquals(SimilarCategory.ADULT,
            SimilarSources.classify(context, "https://beeg.com/v/1", "", ""))
        assertEquals(SimilarCategory.ADULT,
            SimilarSources.classify(context, "https://porn300.com/v/1", "", ""))
    }

    @Test
    fun thePerformerSectionHasItsOwnLabelInBothLanguages() {
        val en = context.createConfigurationContext(
            android.content.res.Configuration(context.resources.configuration).apply {
                setLocale(java.util.Locale("en"))
            })
        val ar = context.createConfigurationContext(
            android.content.res.Configuration(context.resources.configuration).apply {
                setLocale(java.util.Locale("ar"))
            })
        assertTrue(en.getString(R.string.similar_group_performer).isNotBlank())
        assertTrue(ar.getString(R.string.similar_group_performer).isNotBlank())
        assertTrue(en.getString(R.string.similar_no_performer).isNotBlank())
        assertTrue(ar.getString(R.string.similar_no_performer).isNotBlank())
        assertTrue("the actor label is missing", ar.getString(R.string.similar_group_actor).isNotBlank())
    }

    @Test
    fun thePerformerComesFromTheNameDashTitleShape() {
        // The link the TeMo agent tested with.
        assertEquals("Alison Tyler",
            SimilarVideos.performerFromTitle("Alison Tyler - It's Step mother's day"))
        assertEquals("Alison Tyler",
            SimilarVideos.performerFromTitle("Alison Tyler \u2013 Another scene"))
        assertEquals("\u0646\u0648\u0631 \u0627\u0644\u0634\u0631\u064a\u0641",
            SimilarVideos.performerFromTitle("\u0646\u0648\u0631 \u0627\u0644\u0634\u0631\u064a\u0641 - \u0645\u0634\u0647\u062f"))
        assertEquals("", SimilarVideos.performerFromTitle("Studio 2024 - Something"))
        assertEquals("", SimilarVideos.performerFromTitle("a simple sentence - more"))
        assertEquals("", SimilarVideos.performerFromTitle("Single - Title"))
        assertEquals("", SimilarVideos.performerFromTitle("No separator here at all"))
    }

    @Test
    fun everyAdultSourceThatAnswersASearchIsInTheAdultBranch() {
        val ids = SimilarSources.forCategory(context, SimilarCategory.ADULT)
            .filter { it.searchable }.map { it.id.lowercase() }
        for (expected in listOf("pornhub", "txxx", "hclips", "redtube")) {
            assertTrue("adult search lost " + expected, ids.any { it.contains(expected) })
        }
        assertTrue("Unreliable suggestions must stay disabled", "eporner" !in ids)
    }
}
