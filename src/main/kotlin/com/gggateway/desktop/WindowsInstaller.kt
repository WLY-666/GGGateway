package com.gggateway.desktop

import com.gggateway.gateway.*
import com.gggateway.gateway.ReleaseUpdates.Companion.INSTALLER_NAME
import com.sun.nio.file.ExtendedOpenOption
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

internal class InstallerError(message: String) : IOException(message)

private val installerClient by lazy {
    OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.MINUTES)
        .readTimeout(30, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val url = chain.request().url
            if (
                !url.isHttps ||
                    url.port != 443 ||
                    url.host !in
                        setOf(
                            "github.com",
                            "release-assets.githubusercontent.com",
                            "objects.githubusercontent.com",
                            "github-releases.githubusercontent.com",
                        )
            )
                throw InstallerError("安装包下载地址异常，已停止下载。")
            chain.proceed(chain.request())
        }
        .build()
}

internal data class InstallerAsset(val size: Long?, val sha256: String) {
    companion object {
        fun parse(version: String, body: String): InstallerAsset {
            val release = parseJson(body)
            if (
                release["tag_name"].text != "v$version" ||
                    release["prerelease"].boolean != false ||
                    release["draft"].boolean != false
            )
                throw InstallerError("该版本已不可用，请重新检查更新。")
            val asset =
                release["assets"].items.singleOrNull {
                    it["name"].text == INSTALLER_NAME && it["state"].text == "uploaded"
                }
            val size = asset?.get("size").long
            val digest = asset?.get("digest").text
            if (
                size == null ||
                    size !in 1..512L * 1024 * 1024 ||
                    digest == null ||
                    !Regex("sha256:[0-9a-fA-F]{64}").matches(digest)
            )
                throw InstallerError("发布页缺少有效的安装包大小或 SHA-256 校验值。")
            return InstallerAsset(size, digest.substringAfter(':'))
        }

        fun fromChecksums(body: String): InstallerAsset {
            val pattern = Regex("([A-Fa-f0-9]{64}) +${Regex.escape(INSTALLER_NAME)}")
            val hash =
                body
                    .lineSequence()
                    .mapNotNull { pattern.matchEntire(it)?.groupValues?.get(1) }
                    .singleOrNull() ?: throw InstallerError("无法确认安装包的 SHA-256 校验值。")
            return InstallerAsset(null, hash)
        }
    }

    fun verify(
        input: InputStream,
        context: CoroutineContext,
        output: OutputStream? = null,
        progress: (Int) -> Unit = {},
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        val expected = checkNotNull(size)
        val buffer = ByteArray(64 * 1024)
        var bytes = 0L
        var last = -1
        while (true) {
            context.ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            bytes += count
            if (bytes > expected) throw InstallerError("安装包超出预期大小。")
            digest.update(buffer, 0, count)
            output?.write(buffer, 0, count)
            val percent = (bytes * 100 / expected).toInt()
            if (percent != last) {
                progress(percent)
                last = percent
            }
        }
        if (bytes != expected || !HexFormat.of().formatHex(digest.digest()).equals(sha256, true))
            throw InstallerError("安装包校验失败，请重新下载。")
    }
}

internal class PreparedInstaller(val file: File, private val asset: InstallerAsset) {
    suspend fun launch(
        start: (File) -> Unit = { ProcessBuilder(it.absolutePath).directory(it.parentFile).start() }
    ) =
        withContext(Dispatchers.IO) {
            // Exclude writers between the final verification and process creation.
            Files.newInputStream(
                    file.toPath(),
                    StandardOpenOption.READ,
                    ExtendedOpenOption.NOSHARE_WRITE,
                    ExtendedOpenOption.NOSHARE_DELETE,
                )
                .use { input ->
                    asset.verify(input, coroutineContext)
                    ensureActive()
                    start(file)
                }
        }
}

internal class WindowsInstaller(
    private val directory: File,
    private val source: ReleaseUpdates,
    private val metadata: suspend (String) -> String? = source::releaseByVersion,
    private val client: OkHttpClient = installerClient,
) {
    fun cleanOldDownloads() {
        directory.listFiles()?.forEach {
            if (it.isFile && it.name.matches(Regex("GGGateway-[0-9]+\\.(part|exe)"))) it.delete()
        }
    }

    // Called on the IO dispatcher. Cancel the socket even while a blocking read is waiting.
    private suspend fun <T> fetch(url: String, read: (ResponseBody) -> T): T {
        val request =
            Request.Builder()
                .url(url)
                .header("User-Agent", "GGGateway/${source.installedVersionText}")
                .build()
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancelCallOffMain(call) }
            continuation.resumeWith(
                runCatching {
                    call.execute().use { response ->
                        if (response.code != 200) throw IOException("HTTP ${response.code}")
                        read(response.body ?: throw IOException("Empty response"))
                    }
                }
            )
        }
    }

    suspend fun download(version: String, progress: (Int) -> Unit): PreparedInstaller {
        require(source.newerVersion(version) != null)
        // A cached version is only a hint. Re-read the tag before downloading.
        val release = metadata(version)
        val base = "${source.repositoryUrl}/releases/download/v$version"
        var partial: File? = null
        var ready: File? = null
        try {
            return withContext(Dispatchers.IO) {
                val asset =
                    if (release != null) InstallerAsset.parse(version, release)
                    else
                        fetch("$base/SHA256SUMS.txt") { body ->
                            val bytes = body.byteStream().readNBytes(16385)
                            if (bytes.size > 16384) throw InstallerError("校验文件过大。")
                            InstallerAsset.fromChecksums(bytes.decodeToString())
                        }
                directory.mkdirs()
                val temp = File.createTempFile("GGGateway-", ".part", directory)
                partial = temp
                val verified =
                    fetch("$base/$INSTALLER_NAME") { body ->
                        val length = body.contentLength()
                        val expected = asset.size ?: length
                        if (
                            expected !in 1..512L * 1024 * 1024 ||
                                (length >= 0 && length != expected)
                        )
                            throw InstallerError("安装包大小不符，请重新下载。")
                        val known = asset.copy(size = expected)
                        temp.outputStream().use {
                            known.verify(body.byteStream(), coroutineContext, it, progress)
                        }
                        known
                    }
                val exe = directory.resolve("${temp.nameWithoutExtension}.exe")
                Files.move(temp.toPath(), exe.toPath())
                ready = exe
                PreparedInstaller(exe, verified)
            }
        } catch (e: Exception) {
            partial?.delete()
            ready?.delete()
            throw e
        }
    }
}
