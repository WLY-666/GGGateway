package com.gggateway.desktop

import com.gggateway.gateway.*
import java.io.File
import java.net.*
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue

class WindowsTest {
    private fun scratch(run: (File) -> Unit) {
        val dir = Files.createTempDirectory("GGGateway 中文 ").toFile()
        try {
            run(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun protectedSettingsSurviveRestartAndDetectDamage() = scratch { root ->
        val file = SettingsFile(root)
        val settings = file.read()
        assertEquals(settings, file.read())
        assertFalse(settings.config.allowLan || settings.config.cloudflareTunnelEnabled)
        val path = root.resolve("settings.dpapi")
        assertFalse(path.readBytes().decodeToString().contains(settings.config.apiKey))
        val update = settings.copy(accounts = listOf(Account(label = "本机测试")))
        file.save(update)
        assertEquals(update, file.read())
        path.writeText("broken")
        assertFails { file.read() }
        assertEquals("broken", path.readText())
    }

    private fun http(c: GatewayConfig, path: String, host: String, key: String? = null): Int {
        Socket("127.0.0.1", c.port).use { socket ->
            socket.soTimeout = 5000
            val header = key?.let { "x-api-key: $it\r\n" }.orEmpty()
            val request =
                "GET $path HTTP/1.1\r\nHost: $host:${c.port}\r\n${header}Connection: close\r\n\r\n"
            socket.getOutputStream().write(request.toByteArray())
            return socket.getInputStream().bufferedReader().readLine().split(' ')[1].toInt()
        }
    }

    @Test
    fun ipv4AndLanAuthenticationRestartAndRelease() = scratch { root ->
        DesktopRuntime(root, File("unused")).use { rt ->
            runBlocking {
                val port = ServerSocket(0).use { it.localPort }
                val c = rt.state.snapshot.config.copy(port = port, ipv6Loopback = false)
                rt.apply(c)
                rt.toggle()
                for (path in listOf("/v1/models", "/v1beta/models")) {
                    assertEquals(401, http(c, path, "127.0.0.1"))
                    assertEquals(401, http(c, path, "127.0.0.1", "bad-key"))
                    assertEquals(200, http(c, path, "127.0.0.1", c.apiKey))
                }
                assertEquals(403, http(c, "/v1/models", "192.168.1.23", c.apiKey))
                assertFailsWith<IllegalArgumentException> {
                    rt.apply(c.copy(cloudflareTunnelEnabled = true))
                }
                assertEquals(GatewayPhase.RUNNING, rt.server.phase.value)
                rt.apply(c.copy(allowLan = true))
                assertEquals(200, http(c, "/v1/models", "192.168.1.23", c.apiKey))
                assertEquals(401, http(c, "/v1/models", "192.168.1.23"))
                assertEquals(403, http(c, "/v1/models", "evil.test", c.apiKey))
                rt.toggle()
                assertNull(rt.server.boundPort)
                ServerSocket(port).close()
            }
        }
    }

    @Test
    fun offlineWebViewIsolation() = scratch { root ->
        val exe = File("../../Windows/WebHost/bin/Release/net48/GGWeb.exe").canonicalFile
        assumeTrue("Build WebHost in Release mode first", exe.exists())
        runBlocking {
            val id = UUID.randomUUID().toString()
            val blank = UUID.randomUUID().toString()
            WebSession(exe, root, id).use { first ->
                assertTrue(first.exchange(command("check")).containsKey("version"))
                first.exchange(
                    command("seed") {
                        put(
                            "rows",
                            codec.encodeToJsonElement(
                                listOf(CookieSeed("GG_TEST", "synthetic", ".google.com"))
                            ),
                        )
                        put("remember", true)
                    }
                )
                assertTrue(
                    first
                        .exchange(command("material"))["studio"]
                        .toString()
                        .contains("GG_TEST=synthetic")
                )
                WebSession(exe, root, blank).use { second ->
                    assertFalse(
                        second
                            .exchange(command("material"))["studio"]
                            .toString()
                            .contains("GG_TEST")
                    )
                }
            }
        }
    }
}
