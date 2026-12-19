package com.gggateway.desktop

import com.gggateway.gateway.*
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.test.*
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody

class DesktopUpdatesTest {
    private val source = checkNotNull(ReleaseUpdates.create("example/GGGateway", "0.1.6"))
    private val bytes = ByteArray(200000) { it.toByte() }
    private val digest =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
    private val release =
        """
        {"tag_name":"v0.1.7","draft":false,"prerelease":false,
         "assets":[{"name":"GGGateway-Windows-x64-Setup.exe","state":"uploaded",
             "size":${bytes.size},"digest":"sha256:$digest","browser_download_url":"https://invalid.example"}]}
    """
            .trimIndent()

    private fun inTemp(block: suspend (File) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("GGGateway-update-test-").toFile()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun persistedChecksAreThrottledAndSkipsCanBeOpenedExplicitly() = inTemp { root ->
        val prefs = root.resolve("updates.properties")
        var time = 1L
        var checks = 0
        fun coordinator() =
            ReleaseUpdateCoordinator(
                source,
                store = DesktopUpdateStore(prefs),
                nowMillis = { time },
                fetchLatest = {
                    checks++
                    if (checks == 1) throw java.io.IOException()
                    "0.1.7"
                },
            )
        coordinator().check()
        val second = coordinator()
        second.check()
        assertEquals(2, checks)
        second.skip("0.1.7")
        val third = coordinator()
        third.check()
        assertEquals(2, checks)
        assertNull(third.activePrompt.value)
        third.showAvailable()
        assertEquals("0.1.7", third.activePrompt.value?.version)
        third.setAutoCheckEnabled(false)
        time += 25 * 3600000
        val fourth = coordinator()
        assertFalse(fourth.autoCheckEnabled.value)
        fourth.check()
        assertEquals(2, checks)
        fourth.check(manual = true)
        assertEquals(3, checks)
        assertNull(fourth.activePrompt.value)
    }

    @Test
    fun fallbackRequiresExactRepositoryAssetAndUnambiguousHash() {
        val name = "GGGateway-Windows-x64-Setup.exe"
        val url = "https://github.com/example/GGGateway/releases/download/v0.1.7/$name"
        assertEquals("0.1.7", source.installerVersion(url))
        assertNull(source.installerVersion(url.replace("example", "other")))
        assertNull(source.installerVersion(url.replace("0.1.7", "0.1.7-rc")))
        assertNull(source.installerVersion(url + "?other"))
        assertNull(source.installerVersion("0.1.7"))
        val line = "${digest.uppercase()}  $name\r\n"
        assertEquals(
            digest,
            InstallerAsset.fromChecksums("${digest}  other.zip\r\n$line").sha256.lowercase(),
        )
        assertFailsWith<InstallerError> { InstallerAsset.fromChecksums(line + line) }
        assertFailsWith<InstallerError> {
            InstallerAsset.fromChecksums(line.replace(name, "other.exe"))
        }
    }

    @Test
    fun rejectsWrongTagDraftAndMissingIntegrityData() {
        for (s in
            listOf(
                release.replace("v0.1.7", "v0.1.8"),
                release.replace("false", "true"),
                release.replace("uploaded", "starter"),
                release.replace(digest, "invalid"),
                release.replace("digest", "absent"),
                release.replace("200000", "0"),
            )) {
            assertFailsWith<InstallerError> { InstallerAsset.parse("0.1.7", s) }
        }
    }

    private fun installer(root: File, data: ByteArray = bytes) =
        WindowsInstaller(
            root,
            source,
            { release },
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    assertEquals(
                        "https://github.com/example/GGGateway/releases/download/v0.1.7/GGGateway-Windows-x64-Setup.exe",
                        chain.request().url.toString(),
                    )
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(data.toResponseBody())
                        .build()
                }
                .build(),
        )

    @Test
    fun verifiesDownloadAndChecksItAgainAtLaunch() = inTemp { root ->
        val progress = mutableListOf<Int>()
        val ready = installer(root).download("0.1.7") { progress.add(it) }
        assertEquals(100, progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
        var starts = 0
        ready.launch {
            assertContentEquals(bytes, it.readBytes())
            starts++
        }
        ready.file.writeBytes(bytes.reversedArray())
        assertFailsWith<InstallerError> { ready.launch { starts++ } }
        assertEquals(1, starts)
        installer(root).cleanOldDownloads()
        assertTrue(root.listFiles()!!.isEmpty())
    }

    @Test
    fun badSizeHashDowngradeAndCancellationLeaveNoExecutable() = inTemp { root ->
        assertFailsWith<IllegalArgumentException> { installer(root).download("0.1.6") {} }
        for (data in listOf(bytes.copyOf(100), bytes.reversedArray())) assertFailsWith<
            InstallerError
        > {
            installer(root, data).download("0.1.7") {}
        }
        coroutineScope {
            val job = launch {
                installer(root).download("0.1.7") { cancel() }
                fail("download continued after cancellation")
            }
            job.join()
            assertTrue(job.isCancelled)
        }
        assertTrue(root.listFiles()!!.isEmpty())
    }
}
