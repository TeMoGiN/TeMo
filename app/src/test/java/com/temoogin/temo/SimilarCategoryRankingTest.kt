package com.temoogin.temo

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
class SimilarCategoryRankingTest {
    private fun row(id: String, title: String, categories: String = "", tags: String = "") = SimilarItem(
        id = id, title = title, channel = "Casey Rivera", durationSec = 60L, viewCount = 1L,
        thumbnail = "", link = "https://example.invalid/video/$id", categories = categories, tags = tags
    )

    private val primary = row("matched", "Casey Rivera - Massage tutorial", "massage")
    private val incidental = row("incidental", "Casey Rivera - Weekend compilation", "compilation", "massage")
    private val source = SiteMeta(categories = "massage", tags = "compilation,hd")
    private fun terms() = SimilarVideos.categoryTerms("Casey Rivera - Massage tutorial", source)

    @Test
    fun primaryCategoryWinsOverConflictingIncidentalTag() {
        assertEquals(listOf("massage"), terms())
        assertEquals(listOf("matched", "incidental"), SimilarVideos.rankPerformerRows(
            listOf(incidental), listOf(primary, primary), terms()).map { it.id })
    }

    @Test
    fun tagsOnlyRequireTitleCorroborationAndNoEvidenceDoesNotPromote() {
        val incidentalTag = row("tag", "Casey Rivera - Weekend compilation", tags = "massage")
        val corroboratedTag = row("both", "Casey Rivera - Massage basics", tags = "massage")
        val titleOnly = row("title", "Casey Rivera - Massage basics")
        assertEquals(listOf("both", "tag", "title"), SimilarVideos.rankPerformerRows(
            listOf(incidentalTag, titleOnly), listOf(corroboratedTag), terms()).map { it.id })
        assertEquals(emptyList<String>(), SimilarVideos.categoryTerms(
            "Casey Rivera - Highlights", SiteMeta(tags = "hd,tattoo,blonde")))
    }

    @Test
    fun actualSimilarActivityShowsRankedRowsInOrder() {
        val app = RuntimeEnvironment.getApplication()
        val expected = SimilarVideos.rankPerformerRows(listOf(incidental), listOf(primary), terms())
        val rows = JSONArray()
        expected.forEach { item -> rows.put(JSONObject().put("id", item.id).put("title", item.title)
            .put("channel", item.channel).put("link", item.link).put("duration", item.durationSec)
            .put("categories", item.categories).put("tags", item.tags)) }
        val state = JSONObject().put("link", "https://example.invalid/video/input")
            .put("title", "Casey Rivera - Massage tutorial").put("actor", "Casey Rivera")
            .put("sections", JSONArray().put(JSONObject()
                .put("label", app.getString(R.string.similar_group_performer, "Casey Rivera"))
                .put("items", rows)))
        app.getSharedPreferences("temo_similar", Context.MODE_PRIVATE).edit().putString("state", state.toString()).commit()
        val controller = Robolectric.buildActivity(SimilarActivity::class.java, Intent(app, SimilarActivity::class.java)).setup()
        val activity = controller.get()
        val list = activity.findViewById<ViewGroup>(R.id.rvSimilar)
        val width = (379 * activity.resources.displayMetrics.density).toInt()
        list.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        list.layout(0, 0, width, list.measuredHeight)
        val labels = texts(list).toList()
        assertTrue(labels.contains(primary.title))
        assertTrue(labels.indexOf(primary.title) < labels.indexOf(incidental.title))
        val bitmap = Bitmap.createBitmap(width, list.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xff121212.toInt())
        list.draw(canvas)
        File("/downloads/temo-primary-category-order.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
    }

    private fun texts(view: View): Sequence<String> = sequence {
        if (view is TextView) yield(view.text.toString())
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(texts(view.getChildAt(i)))
    }
}
