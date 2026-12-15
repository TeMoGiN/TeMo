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
                        .put("720p HD", JSONObject().put("src", "https://vid.example.eporner.com/720.mp4")
                            .put("type", "video/mp4").put("labelShort", "720p"))
                        .put("1080p HD", JSONObject().put("src", "https://vid.example.eporner.com/1080.mp4")
                            .put("type", "video/mp4").put("labelShort", "1080p"))
                        .put("240p", JSONObject().put("src", "http://vid.example.eporner.com/240.mp4")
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
                        JSONObject().put("src", "http://vid.example.eporner.com/360.mp4")))).toString()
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
        assertEquals("https://vid.example.eporner.com/1080.mp4", meta.formats.first().mediaUrl)
        assertEquals("best", meta.formats.first().formatSelector)
    }

    @Test fun metaIsNullWhenTheProviderGaveNothingSoTheRealErrorShows() {
        assertNull(EpornerHttps.meta(url, "Best quality", "Video + audio", fetch = { null }, identity = { null }))
        val noStreams = EpornerHttps.meta(url, "Best quality", "Video + audio",
            fetch = fetch(mapOf("https://www.eporner.com/video-Fixture4/" to "<html>no player</html>")),
            identity = { null })
        assertNull(noStreams)
    }

    @Test fun onlyTheProvidersOwnHttpsMediaHostsAreAccepted() {
        for (good in listOf(
            "https://vid-s3-c50-ca-cdn.eporner.com/abc/1080.mp4",
            "https://www.eporner.com/media/1080.mp4",
            "https://vid.eporner.com./media/1080.mp4"
        )) {
            assertTrue(good, EpornerHttps.isProviderMedia(good))
        }
        for (bad in listOf(
            "http://vid.eporner.com/media/1080.mp4",
            "https://evil.example/media/1080.mp4",
            "https://eporner.com.evil.example/media/1080.mp4",
            "https://vid.eporner.com@evil.example/media/1080.mp4",
            "https://vid.eporner.com:8443/media/1080.mp4",
            "https://127.0.0.1/media/1080.mp4",
            "https://192.168.1.5/eporner.com/1080.mp4",
            "https://eporner.com/1080.mp4",
            "https://vid.eporner.com/",
            "not a url",
            ""
        )) {
            assertFalse(bad, EpornerHttps.isProviderMedia(bad))
        }
    }

    @Test fun theServiceFetchesADirectFileOnlyWhenItIsAProviderMediaAddress() {
        val page = "https://www.eporner.com/video-Fixture4/scene/"
        val media = "https://vid-s3-c50-ca-cdn.eporner.com/abc/1080.mp4"
        assertEquals(media, DownloadService.downloadTarget(page, media, direct = true))
        assertEquals(page, DownloadService.downloadTarget(page, "http://vid.eporner.com/1080.mp4", true))
        assertEquals(page, DownloadService.downloadTarget(page, "https://evil.example/1080.mp4", true))
        assertEquals(page, DownloadService.downloadTarget(page, "https://192.168.1.5/1080.mp4", true))
        assertEquals(page, DownloadService.downloadTarget(page, media, direct = false))
        assertEquals(page, DownloadService.downloadTarget(page, "", true))
    }

    @Test fun everyRedirectHopIsCheckedAndRelativeHopsResolve() {
        val here = "https://vid.example.eporner.com/a/1080.mp4"
        assertEquals("https://vid.example.eporner.com/a/720.mp4",
            DirectMedia.resolveHop(here, "/a/720.mp4"))
        assertEquals("https://other.eporner.com/x.mp4",
            DirectMedia.resolveHop(here, "https://other.eporner.com/x.mp4"))
        assertNull(DirectMedia.resolveHop(here, "http://vid.example.eporner.com/a/720.mp4"))
        assertNull(DirectMedia.resolveHop(here, "https://evil.example/a.mp4"))
        assertNull(DirectMedia.resolveHop(here, "//evil.example/a.mp4"))
        assertNull(DirectMedia.resolveHop(here, "https://192.168.1.5/a.mp4"))
        assertNull(DirectMedia.resolveHop(here, null))
        assertNull(DirectMedia.resolveHop(here, "  "))
    }

    @Test fun aRefusedAddressStopsTheCopyInsteadOfFallingBack() {
        val out = java.io.File.createTempFile("temo-direct", ".mp4")
        try {
            val thrown = assertThrows(IllegalStateException::class.java) {
                DirectMedia.copy("https://evil.example/a.mp4", out)
            }
            assertTrue(thrown.message!!.contains("outside the provider"))
            assertEquals(0L, out.length())
        } finally {
            out.delete()
        }
    }

    @Test fun onlyWholeFilesAreOfferedAndNamesComeFromTheTitle() {
        assertTrue(EpornerHttps.isWholeFile("video/mp4", "https://vid.example.eporner.com/a.mp4"))
        assertTrue(EpornerHttps.isWholeFile("", "https://vid.example.eporner.com/a.mp4"))
        assertFalse(EpornerHttps.isWholeFile("application/vnd.apple.mpegurl", "https://vid.example.eporner.com/a.m3u8"))
        assertFalse(EpornerHttps.isWholeFile("video/mp4", "https://vid.example.eporner.com/a.m3u8"))
        assertFalse(EpornerHttps.isWholeFile("video/mp4", "https://vid.example.eporner.com/a.mpd"))
        assertEquals("Alison Tyler.mp4", DirectMedia.fileName("Alison Tyler"))
        assertEquals("a_b_c__.mp4", DirectMedia.fileName("a/b:c*?"))
        assertEquals("video.mp4", DirectMedia.fileName("   "))
    }
}
