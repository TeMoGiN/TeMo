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
}
