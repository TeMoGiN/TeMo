package com.temoogin.temo

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ar-rEG-w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SimilarMetadataPresentationTest {
    private fun row(id: String, title: String, sec: Long, views: Long, thumb: String = "", host: String = "a.example.invalid") =
        SimilarItem(id, title, "Casey Rivera", sec, views, thumb, "https://$host/video/$id", categories = "massage")

    @Test fun rankingUsesDurationThenViewsAndMissingTimeFallsBackToViews() {
        val items = listOf(row("unknown", "Unknown", 0, 9000), row("far", "Far", 150, 4000),
            row("nearLow", "Near low", 110, 99), row("nearHigh", "Near high", 130, 100))
        assertEquals(listOf("nearHigh", "nearLow", "far", "unknown"), SimilarVideos.rankStrict(items, 120).map { it.id })
        assertEquals(listOf("unknown", "far", "nearHigh", "nearLow"), SimilarVideos.rankStrict(items, 0).map { it.id })
    }

    @Test fun copiesNeedDistinctiveTitlePreciseDurationAndMatchingImage() {
        val base = row("one", "Casey Rivera - Full shoulder massage tutorial", 129, 5100,
            "https://cdn.example.invalid/frames/asset1234.jpg?size=large")
        val duplicate = base.copy(id = "two", link = "https://b.example.invalid/video/two",
            thumbnail = "https://cdn.example.invalid/frames/asset1234.jpg?size=small")
        val differentImage = duplicate.copy(id="distinct", thumbnail="https://cdn.example.invalid/frames/asset1235.jpg")
        val unknownTime = duplicate.copy(id="unknown", durationSec=0)
        val generic = base.copy(id="generic", title="Massage tutorial")
        assertTrue(SimilarVideos.sameCrossSiteClip(base, duplicate))
        assertFalse(SimilarVideos.sameCrossSiteClip(base, differentImage))
        assertFalse(SimilarVideos.sameCrossSiteClip(base, unknownTime))
        assertFalse(SimilarVideos.sameCrossSiteClip(generic, generic.copy(id="generic2")))
        assertEquals(listOf("one", "distinct", "unknown"),
            SimilarVideos.withoutCrossSiteCopies(listOf(base, duplicate, differentImage, unknownTime)).map { it.id })
    }

    @Test fun actualScreenShowsOriginalThenRankedMatchesAndHonestMetadata() {
        val app = RuntimeEnvironment.getApplication()
        val controller = Robolectric.buildActivity(SimilarActivity::class.java, Intent(app, SimilarActivity::class.java)).setup()
        val activity = controller.get()
        val header = activity.getString(R.string.similar_group_original)
        val original = row("original", "Casey Rivera - Basics of shoulder massage", 120, 6200)
        val nearer = row("near", "Casey Rivera - Quick shoulder massage tutorial", 125, 2100,
            "https://cdn.example.invalid/frames/asset1234.jpg")
        val duplicate = nearer.copy(id = "copy", link = "https://b.example.invalid/video/copy", viewCount = 10)
        val farther = row("far", "Casey Rivera - Longer massage treatment walkthrough", 206, 9900)
        val unknown = row("missing", "Casey Rivera - Gentle massage sequence", 0, 0)
        val other = row("other", "Casey Rivera - Weekend highlights", 0, 0).copy(categories = "compilation")
        val sections = listOf(header to listOf(original)) + activity.adultSections(
            listOf(original, farther, duplicate, unknown, nearer, other), "Casey Rivera",
            SimilarVideos.CategoryMatch("massage"), original.id, original.url, original)
        assertEquals(listOf("near", "far", "missing"), sections[1].second.map { it.id })
        val render = activity.javaClass.getDeclaredMethod("render", List::class.java, SimilarCategory::class.java)
        render.isAccessible = true
        render.invoke(activity, sections, SimilarCategory.ADULT)
        val list = activity.findViewById<ViewGroup>(R.id.rvSimilar)
        val w = (379 * activity.resources.displayMetrics.density).toInt()
        list.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        list.layout(0, 0, w, list.measuredHeight)
        val text = allTexts(list).toList()
        assertTrue(text.indexOf(header) >= 0)
        assertTrue(text.indexOf(original.title) in (text.indexOf(header) + 1) until text.indexOf(activity.getString(R.string.similar_group_strict)))
        assertTrue(text.indexOf(nearer.title) < text.indexOf(farther.title))
        assertTrue(text.indexOf(unknown.title) < text.indexOf(activity.getString(R.string.similar_group_unverified)))
        val unavailable = activity.getString(R.string.similar_metadata_unknown)
        assertTrue(text.contains(activity.getString(R.string.similar_stats, unavailable, unavailable)))
        val bitmap = Bitmap.createBitmap(w, list.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xff121212.toInt())
        list.draw(canvas)
        File("/downloads/temo-ranked-original-metadata.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
    }

    private fun allTexts(view: View): Sequence<String> = sequence {
        if (view is TextView) yield(view.text.toString())
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(allTexts(view.getChildAt(i)))
    }
}
