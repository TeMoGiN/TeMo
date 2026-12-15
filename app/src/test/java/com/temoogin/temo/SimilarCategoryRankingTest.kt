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
    private val differentPerson = row("different", "Jamie Taylor - Massage tutorial", "massage")
    private val source = SiteMeta(categories = "massage", tags = "compilation,hd")
    private val actor = "Casey Rivera"
    private fun category() = SimilarVideos.resolveCategory("Casey Rivera - Massage tutorial", source)

    @Test
    fun onlyConfirmedCategoryAndPerformerCanEnterTopSection() {
        val titleOnly = row("title", "Casey Rivera - Massage basics")
        val tagsOnly = row("tags", "Casey Rivera - Weekend highlights", tags = "massage")
        val corroborated = row("both", "Casey Rivera - Massage basics", tags = "massage")
        val missingName = row("fuzzy", "Massage tutorial", "massage").copy(channel = "Casey Rivera Studio")
        val (strict, other) = SimilarVideos.splitPerformerRows(
            listOf(incidental, differentPerson, titleOnly, tagsOnly, primary, missingName, corroborated),
            actor, category())
        assertEquals(listOf("matched", "both"), strict.map { it.id })
        assertEquals(listOf("incidental", "different", "title", "tags", "fuzzy"), other.map { it.id })
    }

    @Test
    fun unknownAndConflictingEvidenceNeverPassAndDuplicateCannotDisagree() {
        assertEquals(null, SimilarVideos.verifiedCategory("Casey Rivera - Highlights", SiteMeta(tags = "hd,tattoo")))
        assertEquals(null, SimilarVideos.verifiedCategory("Casey Rivera - Massage basics",
            SiteMeta(categories = "compilation", tags = "massage")))
        val (strict, other) = SimilarVideos.splitPerformerRows(
            listOf(primary, primary.copy(categories = "compilation"), incidental), actor, category(), selfId = "incidental")
        assertEquals(emptyList<String>(), strict.map { it.id })
        assertEquals(listOf("matched"), other.map { it.id })
    }

    @Test
    fun narrowTopicDoesNotCollapseIntoBroadGenre() {
        val original = SimilarVideos.resolveCategory("Casey Rivera - It's Step mother's day",
            SiteMeta(categories = "milf", tags = "stepmom"))
        assertEquals(SimilarVideos.CategoryMatch("step mother"), original)
        val matching = row("specific", "Casey Rivera - Step-mom's day", "milf", "stepmom")
        val broad = row("broad", "Casey Rivera - MILF highlights", "milf", "stepmom")
        val conflict = row("conflict", "Casey Rivera - Step mother's day", "compilation", "stepmom")
        val (strict, other) = SimilarVideos.splitPerformerRows(listOf(broad, matching, conflict), actor, original)
        assertEquals(listOf("specific"), strict.map { it.id })
        assertEquals(listOf("broad", "conflict"), other.map { it.id })
    }

    @Test
    fun titleFallbackUsesSpecificWordsAndStillRequiresPerformer() {
        val category = SimilarVideos.resolveCategory("Casey Rivera - It's Step mother's day", SiteMeta("milf", ""))!!
        assertEquals(true, category.titleFallback)
        assertEquals(listOf("step mother", "stepmom"), category.queryTerms)
        val clear = row("title", "Casey Rivera - Step Mother's day", categories = "milf")
        val joined = row("joined", "Casey Rivera - Stepmom catches up")
        val generic = row("generic", "Casey Rivera - Mother's day", "milf", "stepmom")
        val scattered = row("scattered", "Casey Rivera - Step up for your mother")
        val wrongPerson = row("other", "Jamie Taylor - Step Mother's day", categories = "milf")
        val contradictory = row("ambiguous", "Casey Rivera - Stepmom compilation", "compilation")
        val sameVideo = clear.copy(id = "sample:42", link = "https://www.example.invalid/42/new-slug/")
        val (strict, other) = SimilarVideos.splitPerformerRows(
            listOf(generic, sameVideo, clear, wrongPerson, joined, scattered, contradictory), actor, category,
            selfId = "42", selfUrl = "https://example.invalid/42/old-slug/?feature=share")
        assertEquals(listOf("title", "joined"), strict.map { it.id })
        assertEquals(listOf("generic", "other", "scattered", "ambiguous"), other.map { it.id })
        assertEquals(null, SimilarVideos.resolveCategory("Casey Rivera - Step mother's day", SiteMeta("compilation", "")))
        assertEquals(null, SimilarVideos.resolveCategory("Casey Rivera - Mother's day", SiteMeta("", "stepmom")))
    }

    @Test
    fun oldSavedListOnlyRestoresToOtherResults() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("temo_similar", Context.MODE_PRIVATE).edit().putString("state",
            JSONObject().put("link", "https://www.txxx.com/videos/test-fixture/")
                .put("title", primary.title).put("actor", actor)
                .put("sections", JSONArray().put(JSONObject().put("label", "Old mixed label")
                    .put("items", JSONArray().put(JSONObject().put("id", primary.id)
                        .put("title", primary.title).put("link", primary.link))))).toString()).commit()
        val controller = Robolectric.buildActivity(SimilarActivity::class.java, Intent(app, SimilarActivity::class.java)).setup()
        val activity = controller.get()
        val list = activity.findViewById<ViewGroup>(R.id.rvSimilar)
        val labels = layoutAndTexts(activity, list)
        assertTrue(labels.indexOf(activity.getString(R.string.similar_group_strict_empty)) >= 0)
        assertTrue(labels.indexOf(activity.getString(R.string.similar_group_unverified)) < labels.indexOf(primary.title))
        assertTrue("Old mixed label" !in labels)
        controller.pause().stop().destroy()
    }

    @Test
    fun actualSimilarActivityShowsSeparatedSectionsInOrder() {
        val app = RuntimeEnvironment.getApplication()
        val controller = Robolectric.buildActivity(SimilarActivity::class.java, Intent(app, SimilarActivity::class.java)).setup()
        val activity = controller.get()
        val sections = activity.adultSections(listOf(incidental, differentPerson, primary), actor, category())
        val render = activity.javaClass.getDeclaredMethod("render", List::class.java, SimilarCategory::class.java)
        render.isAccessible = true
        render.invoke(activity, sections, SimilarCategory.ADULT)
        val list = activity.findViewById<ViewGroup>(R.id.rvSimilar)
        val labels = layoutAndTexts(activity, list)
        val top = labels.indexOf(activity.getString(R.string.similar_group_strict))
        val lower = labels.indexOf(activity.getString(R.string.similar_group_unverified))
        assertTrue(top >= 0 && labels.indexOf(primary.title) in (top + 1) until lower)
        assertTrue(labels.indexOf(incidental.title) > lower)
        assertTrue(labels.indexOf(differentPerson.title) > lower)
        val width = list.width
        val bitmap = Bitmap.createBitmap(width, list.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xff121212.toInt())
        list.draw(canvas)
        File("/downloads/temo-strict-category-sections.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
    }

    private fun layoutAndTexts(activity: SimilarActivity, list: ViewGroup): List<String> {
        val width = (379 * activity.resources.displayMetrics.density).toInt()
        list.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        list.layout(0, 0, width, list.measuredHeight)
        return texts(list).toList()
    }

    private fun texts(view: View): Sequence<String> = sequence {
        if (view is TextView) yield(view.text.toString())
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(texts(view.getChildAt(i)))
    }
}
