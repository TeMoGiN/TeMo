package com.temoogin.temo

import android.content.ContextWrapper
import android.content.Intent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import androidx.core.content.FileProvider
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppUpdaterTest {
    @Before fun resetProviderStrategyForNewTestSandbox() {
        ReflectionHelpers.getStaticField<MutableMap<*, *>>(FileProvider::class.java, "sCache").clear()
    }

    private val content = "apk payload for verification testing".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
    private fun withServer(code: Int = 200, block: (String, AtomicInteger) -> Unit) {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val calls = AtomicInteger()
        val worker = Thread {
            try {
                while (!server.isClosed) server.accept().use { request ->
                    request.soTimeout = 3000
                    val input = request.getInputStream().bufferedReader()
                    while (!input.readLine().isNullOrEmpty()) { /* consume headers */ }
                    calls.incrementAndGet()
                    val reason = if (code == 200) "OK" else "Unavailable"
                    val out = request.getOutputStream()
                    out.write("HTTP/1.1 $code $reason\r\nContent-Length: ${content.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(content)
                    out.flush()
                }
            } catch (e: SocketException) {
                if (!server.isClosed) throw e
            }
        }.apply { isDaemon = true; start() }
        try { block("http://127.0.0.1:${server.localPort}/apk", calls) }
        finally { server.close(); worker.join(4000) }
    }

    @Test fun verifiedFileReaches100AndCanBeReusedAfterInstallPermission() = withServer { url, calls ->
        val app = RuntimeEnvironment.getApplication()
        val progress = mutableListOf<Int>()
        val file = runBlocking { AppUpdater.download(app, url, "verified", content.size.toLong(), hash, progress::add) }
        assertTrue(file.readBytes().contentEquals(content))
        assertEquals(listOf(99, 100), progress)
        val retry = runBlocking { AppUpdater.download(app, url, "verified", content.size.toLong(), hash) {} }
        assertEquals(file, retry)
        assertEquals(1, calls.get())
        assertNull(AppUpdater.install(app, file))
        val intent = shadowOf(app).nextStartedActivity
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals(intent.data, intent.clipData?.getItemAt(0)?.uri)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        file.delete()
    }

    @Test fun checksumMismatchDoesNotReach100OrKeepPartialFile() = withServer { url, _ ->
        val app = RuntimeEnvironment.getApplication()
        val progress = mutableListOf<Int>()
        val error = assertThrows(AppUpdater.UpdateException::class.java) {
            runBlocking { AppUpdater.download(app, url, "bad-checksum", content.size.toLong(), "0".repeat(64), progress::add) }
        }
        assertEquals(AppUpdater.Failure.DOWNLOAD, error.failure)
        assertEquals("checksum", error.message)
        assertFalse(100 in progress)
        assertFalse(File(app.cacheDir, "updates/temo-bad-checksum.apk").isFile)
        assertTrue(File(app.cacheDir, "updates").listFiles().orEmpty().none { it.name.endsWith(".part") })
    }

    @Test fun manifestSizeCannotBeOverriddenByHttpContentLength() = withServer { url, _ ->
        val app = RuntimeEnvironment.getApplication()
        val error = assertThrows(AppUpdater.UpdateException::class.java) {
            runBlocking { AppUpdater.download(app, url, "bad-size", content.size.toLong() + 1, hash) {} }
        }
        assertEquals(AppUpdater.Failure.DOWNLOAD, error.failure)
        assertEquals("size", error.message)
    }

    @Test fun networkAndStorageFailuresAreDistinct() = withServer(503) { url, _ ->
        val app = RuntimeEnvironment.getApplication()
        val network = assertThrows(AppUpdater.UpdateException::class.java) {
            runBlocking { AppUpdater.download(app, url, "network") {} }
        }
        assertEquals(AppUpdater.Failure.NETWORK, network.failure)
        val blockingFile = File(app.cacheDir, "bad-cache-root").apply { writeText("not a directory") }
        try {
            val unusableContext = object : ContextWrapper(app) { override fun getCacheDir(): File = blockingFile }
            val storage = assertThrows(AppUpdater.UpdateException::class.java) {
                runBlocking { AppUpdater.download(unusableContext, url, "storage") {} }
            }
            assertEquals(AppUpdater.Failure.STORAGE, storage.failure)
        } finally { blockingFile.delete() }
    }

    @Test fun fileProviderFailureIsReportedAsHandoff() {
        val app = RuntimeEnvironment.getApplication()
        val outside = File(app.dataDir, "outside-provider.apk")
        val failure = assertThrows(AppUpdater.UpdateException::class.java) {
            AppUpdater.install(app, outside)
        }
        assertEquals(AppUpdater.Failure.HANDOFF, failure.failure)
    }
}
