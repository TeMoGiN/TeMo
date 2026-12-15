package com.temoogin.temo

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The HTTPS fallback for one provider's own metadata request. No network: the
 * fetcher is injected, so the parsing, the scheme rule and the "nothing usable
 * means the original error stands" rule are all checked directly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EpornerHttpsTest {
    private val url = "https://www.eporner.com/hd-porn/Fixture4/scene/"
    private val hash = "0123456789abcdef0123456789abcdef"
    private val page = "<script>var hash = \"$hash\";</script>"
    private val body = JSONObject()
        .put("available", true)
        .put(
            "sources", JSONObject()
                .put(
                    "mp4", JSONObject()
                        .put("720p HD", JSONObject().put("src", "https://cdn.example.invalid/720.mp4")
                            .put("type", "video/mp4").put("labelShort", "720p"))
                        .put("1080p HD", JSONObject().put("src", "https://cdn.example.invalid/1080.mp4")
                            .put("type", "video/mp4").put("labelShort", "1080p"))
                        .put("240p", JSONObject().put("src", "http://cdn.example.invalid/240.mp4")
                            .put("type", "video/mp4").put("labelShort", "240p"))
                )
        ).toString()

    private fun fetch(map: Map<String, String>): (String) -> String? = { asked ->
        map.entries.firstOrNull { asked.startsWith(it.key) }?.value
    }

    private val good = fetch(
        mapOf(
            "https://www.eporner.com/video-Fixture4/" to page,
            "https://www.eporner.com/xhr/video/Fixture4?" to body
        )
    )

    @Test fun hashIsTheValueThePagePlayerSends() {
        assertEquals("bd4yv1275p7zbd4yv1275p7z", EpornerHttps.calcHash(hash))
    }

    @Test fun listsHttpsStreamsBestFirstAndDropsCleartext() {
        val streams = EpornerHttps.streams(url, good)
        assertNotNull(streams)
        assertEquals(listOf("1080p", "720p"), streams!!.map { it.label })
        assertEquals(listOf(1080, 720), streams.map { it.height })
        assertTrue(streams.none { it.url.startsWith("http://") })
    }

    @Test fun everyRequestStaysOnTheProviderHostOverHttps() {
        val asked = ArrayList<String>()
        EpornerHttps.streams(url) { asked += it; good(it) }
        assertEquals(2, asked.size)
        assertTrue(asked.all { it.startsWith("https://www.eporner.com/") })
        assertTrue(asked[1].contains("device=generic") && asked[1].contains("fallback=false"))
        assertTrue(asked[1].contains("hash=bd4yv1275p7zbd4yv1275p7z"))
    }

    @Test fun nothingUsableLeavesTheOriginalFailureInPlace() {
        val noHash = fetch(mapOf("https://www.eporner.com/video-Fixture4/" to "<html>no player</html>"))
        assertNull(EpornerHttps.streams(url, noHash))
        val gone = fetch(
            mapOf(
                "https://www.eporner.com/video-Fixture4/" to page,
                "https://www.eporner.com/xhr/video/Fixture4?" to
                    JSONObject().put("available", false).put("message", "removed").toString()
            )
        )
        assertNull(EpornerHttps.streams(url, gone))
        val cleartextOnly = fetch(
            mapOf(
                "https://www.eporner.com/video-Fixture4/" to page,
                "https://www.eporner.com/xhr/video/Fixture4?" to JSONObject().put("available", true)
                    .put("sources", JSONObject().put("mp4", JSONObject().put("360p",
                        JSONObject().put("src", "http://cdn.example.invalid/360.mp4")))).toString()
            )
        )
        assertNull(EpornerHttps.streams(url, cleartextOnly))
        assertNull(EpornerHttps.streams("https://example.invalid/video-Fixture4/", good))
        assertNull(EpornerHttps.streams(url) { null })
    }

    @Test fun metaOffersTheSameStreamsAsDirectFiles() {
        val identity = VideoIdentity("Fixture title", "", "", "", "Fixture4", url, "Eporner", 120, 40)
        val meta = EpornerHttps.meta(url, "Best quality", "Video + audio", good) { identity }
        assertNotNull(meta)
        assertEquals("Fixture title", meta!!.title)
        assertEquals(120L, meta.durationSec)
        assertEquals(3, meta.formats.size)
        assertTrue(meta.formats.all { it.direct && it.mediaUrl.startsWith("https://") })
        assertEquals("https://cdn.example.invalid/1080.mp4", meta.formats.first().mediaUrl)
        assertEquals("best", meta.formats.first().formatSelector)
    }

    @Test fun metaIsNullWhenTheProviderGaveNothingSoTheRealErrorShows() {
        assertNull(EpornerHttps.meta(url, "Best quality", "Video + audio", fetch = { null }, identity = { null }))
        val noStreams = EpornerHttps.meta(url, "Best quality", "Video + audio",
            fetch = fetch(mapOf("https://www.eporner.com/video-Fixture4/" to "<html>no player</html>")),
            identity = { null })
        assertNull(noStreams)
    }
}
