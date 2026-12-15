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
class EpornerHandlingTest {
    private val url = "https://www.eporner.com/hd-porn/Fixture4/scene/"
    private val failure = IllegalStateException("ERROR: [Eporner] Unable to download JSON metadata: [Errno 104] Connection reset by peer")
    private val fixture = JSONObject().put("id", "Fixture4").put("url", url).put("title", "Casey Rivera - Massage basics")
        .put("length_sec", 120).put("views", 40).put("keywords", "massage")

    @Test fun metadataResetOnMatchingManualLinkUsesOnlySameVideoPublicMetadata() {
        var called = 0
        val identity = EpornerHandling.identifyForSimilarity(url, native = { throw failure }) { id ->
            called++
            assertEquals("Fixture4", id)
            SimilarHttp.parseEpornerPublicIdentity(fixture, id)
        }
        assertEquals(1, called)
        assertEquals(SiteMeta(tags = "massage"), identity.fallbackSiteMeta)
        assertEquals(120L, identity.durationSec)
        assertEquals(40L, identity.viewCount)
        assertNull(SimilarHttp.parseEpornerPublicIdentity(fixture, "Different"))
        val wrongLink = JSONObject(fixture.toString()).put("url", url.replace("Fixture4", "Different"))
        assertNull(SimilarHttp.parseEpornerPublicIdentity(wrongLink, "Fixture4"))
    }

    @Test fun nativeSuccessAndUnrelatedOrForbiddenFailuresDoNotUseFallback() {
        val native = VideoIdentity("Original", "", "", "", "Fixture4", url, "Eporner")
        assertSame(native, EpornerHandling.identifyForSimilarity(url, { native }) { error("unexpected fallback") })
        for ((link, problem) in listOf(
            "https://eporner.com.example.invalid/hd-porn/Fixture4/" to failure,
            url to IllegalStateException("Unable to download JSON metadata: HTTP Error 403, connection reset"),
            url to IllegalStateException("Unsupported URL")
        )) {
            val thrown = assertThrows(IllegalStateException::class.java) {
                EpornerHandling.identifyForSimilarity(link, { throw problem }) { error("unexpected fallback") }
            }
            assertSame(problem, thrown)
        }
    }

    @Test fun cachedResultsHideEpornerButKeepItsManuallyPastedOriginalAndOtherProviders() {
        val app = RuntimeEnvironment.getApplication()
        val original = app.getString(R.string.similar_group_original)
        val strict = app.getString(R.string.similar_group_strict)
        val lower = app.getString(R.string.similar_group_unverified)
        fun item(id: String, title: String, link: String, source: String = "") = JSONObject()
            .put("id", id).put("title", title).put("link", link).put("source", source)
        fun section(label: String, vararg rows: JSONObject) = JSONObject()
            .put("label", label).put("items", JSONArray(rows.toList()))
        val sections = JSONArray()
            .put(section(original, item("Fixture4", "Original fixture", url)))
            .put(section(strict, item("ep:Other5", "Broken strict fixture", url.replace("Fixture4", "Other5"))))
            .put(section(lower, item("third:3", "Broken linked fixture", url.replace("Fixture4", "Another6"), "Other Site"),
                item("kept:4", "Working other fixture", "https://example.invalid/video/4", "Other Site")))
        val state = JSONObject().put("link", url).put("title", "Original fixture")
            .put("strictAdultSections", true).put("sections", sections)
        app.getSharedPreferences("temo_similar", Context.MODE_PRIVATE).edit().putString("state", state.toString()).commit()
        val c = Robolectric.buildActivity(SimilarActivity::class.java, Intent(app, SimilarActivity::class.java)).setup()
        val activity = c.get()
        val list = activity.findViewById<ViewGroup>(R.id.rvSimilar)
        val w = (379 * activity.resources.displayMetrics.density).toInt()
        list.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        list.layout(0, 0, w, list.measuredHeight)
        val texts = textOf(list).toList()
        assertTrue("Original fixture" in texts)
        assertTrue("Working other fixture" in texts)
        assertTrue("Broken strict fixture" !in texts)
        assertTrue("Broken linked fixture" !in texts)
        assertTrue(activity.getString(R.string.similar_group_strict_empty) in texts)
        val image = Bitmap.createBitmap(w, list.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(0xff121212.toInt())
        list.draw(canvas)
        File("/downloads/temo-eporner-filtered.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        c.pause().stop().destroy()
    }

    private fun textOf(view: View): Sequence<String> = sequence {
        if (view is TextView) yield(view.text.toString())
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(textOf(view.getChildAt(i)))
    }
}
