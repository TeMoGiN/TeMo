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

    @Test fun actualScreenShowsOriginalThenMatchesInStableOrderAndHonestMetadata() {
        val app = RuntimeEnvironment.getApplication()
        val controller = Robolectric.buildActivity(SimilarActivity::class.java, Intent(app, SimilarActivity::class.java)).setup()
        val activity = controller.get()
        val header = activity.getString(R.string.similar_group_original)
        val original = row("original", "Casey Rivera - Basics of shoulder massage", 120, 6200)
        val nearer = row("near", "Casey Rivera - Quick shoulder massage tutorial", 125, 9900,
            "https://cdn.example.invalid/frames/asset1234.jpg")
        val duplicate = nearer.copy(id = "copy", link = "https://b.example.invalid/video/copy", viewCount = 10)
        val farther = row("far", "Casey Rivera - Longer massage treatment walkthrough", 206, 2100)
        val unknown = row("missing", "Casey Rivera - Gentle massage sequence", 0, 0)
        val other = row("other", "Casey Rivera - Weekend highlights", 0, 0).copy(categories = "compilation")
        val sections = listOf(header to listOf(original)) + activity.adultSections(
            listOf(original, farther, nearer, duplicate, unknown, other), "Casey Rivera",
            SimilarVideos.CategoryMatch("massage"), original.id, original.url, original)
        assertEquals(listOf("far", "near", "missing"), sections[1].second.map { it.id })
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
        assertTrue(text.indexOf(farther.title) < text.indexOf(nearer.title))
        assertTrue(text.indexOf(unknown.title) < text.indexOf(activity.getString(R.string.similar_group_unverified)))
        val unavailable = activity.getString(R.string.similar_metadata_unknown)
        assertTrue(text.contains(activity.getString(R.string.similar_stats, unavailable, unavailable)))
        val bitmap = Bitmap.createBitmap(w, list.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xff121212.toInt())
        list.draw(canvas)
        File("/downloads/temo-stable-original-metadata.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
    }

    @Test fun redtubeParserKeepsVerifiedHttpsRowsAndReportedMetadata() {
        val data = org.json.JSONObject("""{"videos":[
            {"video":{"video_id":123,"url":"https://www.redtube.com/123","title":"Casey Rivera - Massage demo",
            "duration":"7:29","views":23200,"default_thumb":"https://ei.rdtcdn.com/sample1234.jpg","tags":[{"tag_name":"massage"}]}},
            {"video":{"video_id":124,"url":"http://www.redtube.com/124","title":"Cleartext"}},
            {"video":{"video_id":125,"url":"https://example.invalid/125","title":"Other host"}}
        ]}""")
        val row = SimilarHttp.parseRedtube(data, 15).single()
        assertEquals("redtube:123", row.id)
        assertEquals(449L, row.durationSec)
        assertEquals(23200L, row.viewCount)
        assertEquals("massage", row.tags)
        assertEquals(SimilarVideos.CategoryMatch("massage"), SimilarVideos.resolveCategory(row.title, SiteMeta(tags = row.tags)))
    }

    private fun allTexts(view: View): Sequence<String> = sequence {
        if (view is TextView) yield(view.text.toString())
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(allTexts(view.getChildAt(i)))
    }
}
