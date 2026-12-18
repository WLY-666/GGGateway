package com.gggateway.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.gggateway.gateway.*
import com.sun.jna.Native
import com.sun.jna.platform.win32.WinDef.HMENU
import com.sun.jna.win32.StdCallLibrary
import java.awt.SystemTray
import java.awt.event.ActionEvent
import java.io.File
import java.net.*
import java.nio.file.Files
import java.util.UUID
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.test.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue

class WindowsTest {
    @Test
    fun missingIdentityIsOnlyFilledForSameProfileAndRevision() = runBlocking {
        val a = Account(signedIn = true, label = "账号 3", successes = 9)
        val other = Account(signedIn = true)
        val state = GatewayState(GatewayPreferences(accounts = listOf(a, other))) {}
        for (stale in
            listOf(
                a.copy(revision = "old"),
                a.copy(profileId = "other"),
                a.copy(authUser = 1),
            )) state.fillMissingEmail(stale, "wrong@example.org")
        for (bad in
            listOf(
                "",
                "no-email",
                "a@example.org b@example.org",
                "***@example.org",
                "bot@system.gserviceaccount.com",
            )) state.fillMissingEmail(a, bad)
        assertEquals(a, state.account(a.id))
        state.fillMissingEmail(a, "  account3@example.org  ")
        state.fillMissingEmail(a, "different@example.org")
        assertEquals(a.copy(email = "account3@example.org"), state.account(a.id))
        assertEquals(other, state.account(other.id))
        assertFalse(state.account(a.id)!!.maskedEmail.contains("account3"))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun trayRestoresHiddenAppAndRemovesIconOnExit() {
        assumeTrue(SystemTray.isSupported())
        SwingUtilities.invokeAndWait {
            val tray = SystemTray.getSystemTray()
            val previous = tray.trayIcons.toSet()
            val image = ImageIO.read(DesktopRuntime::class.java.getResource("/assets/AppIcon.png"))
            var restored = false
            var registered = false
            // There is deliberately no open JFrame or Compose window here.
            val scene =
                ImageComposeScene(80, 80, density = Density(1f)) {
                    registered =
                        desktopTray(image, GatewayPhase.STOPPED, { restored = true }, {}, {})
                }
            try {
                scene.render().close()
                scene.render().close()
                assertTrue(registered)
                val icon = (tray.trayIcons.toSet() - previous).single()
                assertTrue(icon.toolTip.contains("待机"))
                assertNull(icon.popupMenu)
                icon.actionListeners
                    .single()
                    .actionPerformed(ActionEvent(icon, ActionEvent.ACTION_PERFORMED, "show"))
                assertTrue(restored)
            } finally {
                scene.close()
            }
            assertEquals(previous, tray.trayIcons.toSet())
        }
    }

    private interface MenuReader : StdCallLibrary {
        fun GetMenuStringW(menu: HMENU, id: Int, text: CharArray, size: Int, flags: Int): Int

        fun GetMenuItemCount(menu: HMENU): Int

        fun IsMenu(menu: HMENU): Boolean
    }

    @Test
    fun windowsReadsAllTrayCommandsAsUnicode() {
        val user = Native.load("user32", MenuReader::class.java)
        val expected =
            mapOf(
                GatewayPhase.STOPPED to "启动网关",
                GatewayPhase.STARTING to "取消启动",
                GatewayPhase.RUNNING to "停止网关",
            )
        for ((phase, label) in expected) {
            val previous =
                WindowsMenu.withMenu(phase) { menu ->
                    fun caption(id: Int): String {
                        val buffer = CharArray(80)
                        val count = user.GetMenuStringW(menu, id, buffer, buffer.size, 0)
                        assertTrue(count > 0)
                        return buffer.concatToString(0, count)
                    }
                    assertEquals(4, user.GetMenuItemCount(menu))
                    assertEquals("显示主窗口", caption(WindowsMenu.SHOW))
                    assertEquals(label, caption(WindowsMenu.TOGGLE))
                    assertEquals("退出 GGGateway", caption(WindowsMenu.EXIT))
                    menu
                }
            assertFalse(user.IsMenu(previous))
        }
    }

    @Test
    fun googleLoginCanBeDetectedOnBlankPageWithoutOpeningStudio() = scratch { root ->
        val exe = File("WebHost/bin/Release/net48/GGWeb.exe").canonicalFile
        assumeTrue("Build WebHost in Release mode first", exe.exists())
        runBlocking {
            WebSession(exe, root, UUID.randomUUID().toString()).use { web ->
                suspend fun detected() =
                    web.exchange(command("check")).getValue("signedIn").jsonPrimitive.boolean
                // WebView2 applies AddOrUpdateCookie/DeleteCookie in its browser process.
                // A read immediately after a mutation can still see the previous snapshot.
                suspend fun awaitDetection(expected: Boolean) =
                    withTimeout(2500L) { while (detected() != expected) delay(25) }
                suspend fun setCookie(name: String, expires: Long? = null) {
                    val item =
                        CookieSeed(name, "offline-test-only", ".google.com", expires = expires)
                    web.exchange(
                        command("seed") {
                            put("rows", codec.encodeToJsonElement(listOf(item)))
                            put("remember", true)
                        }
                    )
                }
                // This WebView never navigates or sends the synthetic data to any server.
                assertFalse(detected())
                val noProfile = web.exchange(command("profile") { put("index", 0) })
                assertEquals("", noProfile.getValue("email").jsonPrimitive.content)
                setCookie("GG_TEST")
                assertFalse(detected())
                for (name in listOf("SAPISID", "__Secure-1PAPISID", "__Secure-3PAPISID")) {
                    setCookie(name)
                    awaitDetection(true)
                    val reply = web.exchange(command("material"))
                    val session =
                        SessionMaterial(
                            reply.getValue("upstream").jsonPrimitive.content,
                            reply.getValue("studio").jsonPrimitive.content,
                            0,
                            "",
                            "",
                        )
                    assertTrue(session.hasLogin)
                    setCookie(name, 1000000000L)
                    awaitDetection(false)
                    val cleared = web.exchange(command("material"))
                    assertFalse(
                        SessionMaterial(
                                cleared.getValue("upstream").jsonPrimitive.content,
                                cleared.getValue("studio").jsonPrimitive.content,
                                0,
                                "",
                                "",
                            )
                            .hasLogin
                    )
                }
            }
        }
    }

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
        val exe = File("WebHost/bin/Release/net48/GGWeb.exe").canonicalFile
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
