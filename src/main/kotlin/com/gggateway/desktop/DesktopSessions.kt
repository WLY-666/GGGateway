package com.gggateway.desktop

import com.gggateway.gateway.*
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

internal val codec = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

class SettingsFile(private val root: File) {
    private val file = root.resolve("settings.dpapi")

    fun read(): GatewayPreferences {
        if (!file.exists())
            return GatewayPreferences(config = GatewayConfig(signerMode = SignerMode.FULL_PAGE))
                .also(::save)
        val plain = Crypt32Util.cryptUnprotectData(file.readBytes())
        try {
            val data = codec.decodeFromString<GatewayPreferences>(plain.decodeToString())
            return data.copy(
                config = data.config.normalized().copy(signerMode = SignerMode.FULL_PAGE)
            )
        } finally {
            plain.fill(0)
        }
    }

    fun save(settings: GatewayPreferences) {
        val plain = codec.encodeToString(settings).encodeToByteArray()
        val encrypted =
            try {
                Crypt32Util.cryptProtectData(plain)
            } finally {
                plain.fill(0)
            }
        val temp = Files.createTempFile(root.toPath(), "prefs", ".tmp")
        try {
            Files.write(temp, encrypted)
            Files.move(temp, file.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}

internal fun command(action: String, data: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
    put("op", action)
    data()
}

private fun JsonObject.str(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

internal fun accountEmail(value: String): String =
    value
        .trim()
        .takeIf {
            it.length <= 160 &&
                it.matches(Regex("""[^\s@*]+@[^\s@*]+\.[^\s@*]+""")) &&
                !it.endsWith(".gserviceaccount.com", ignoreCase = true)
        }
        .orEmpty()

internal suspend fun GatewayState.fillMissingEmail(account: Account, value: String) {
    val email = accountEmail(value)
    if (email.isBlank() || account.email.isNotBlank()) return
    updateAccount(account.id, account.revision) {
        if (
            it.profileId == account.profileId &&
                it.authUser == account.authUser &&
                it.signedIn &&
                it.email.isBlank()
        )
            it.copy(email = email)
        else it
    }
}

internal class WebSession(executable: File, profiles: File, profile: String) : AutoCloseable {
    private val process =
        ProcessBuilder(
                executable.absolutePath,
                profiles.absolutePath,
                UUID.fromString(profile).toString(),
            )
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    private val writer = process.outputStream.bufferedWriter(Charsets.UTF_8)
    private val reader = process.inputStream.bufferedReader(Charsets.UTF_8)
    private val lock = Mutex()
    val alive
        get() = process.isAlive

    suspend fun exchange(request: JsonObject): JsonObject =
        lock.withLock {
            withContext(Dispatchers.IO) {
                val watchdog = launch {
                    delay(if (request.str("op") == "login") 600_000L else 75_000L)
                    process.destroyForcibly()
                }
                try {
                    writer.write(request.toString())
                    writer.newLine()
                    writer.flush()
                    val line =
                        reader.readLine() ?: throw GatewayFailure(503, "网页进程已关闭，请重试或检查 WebView2。")
                    val result = codec.parseToJsonElement(line).jsonObject
                    if (result.str("error").isNotEmpty())
                        throw GatewayFailure(502, result.str("error"))
                    result
                } catch (e: java.io.IOException) {
                    throw GatewayFailure(503, "与登录窗口的连接中断，请重试。")
                } finally {
                    watchdog.cancel()
                }
            }
        }

    override fun close() {
        runCatching { writer.close() }
        if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) process.destroyForcibly()
        runCatching { reader.close() }
    }
}

class DesktopSessions(private val state: GatewayState, root: File, private val executable: File) :
    AccountSigner, AutoCloseable {
    private val profiles = root.resolve("profiles").apply { mkdirs() }
    private val sessions = ConcurrentHashMap<String, WebSession>()
    private val editing = ConcurrentHashMap.newKeySet<String>()
    private val siteKey by lazy {
        javaClass.getResourceAsStream("/config/playground-site-key.txt")!!.bufferedReader().use {
            it.readText().trim()
        }
    }

    private fun session(a: Account): WebSession =
        sessions.compute(a.profileId) { id, old ->
            old?.takeIf { it.alive } ?: WebSession(executable, profiles, id)
        }!!

    override fun isEditing(accountId: String) = accountId in editing

    private fun materialOf(a: Account, reply: JsonObject): SessionMaterial {
        val meta = reply["meta"] as? JsonObject
        val headers =
            (meta?.get("templateHeaders") as? JsonObject)
                ?.mapValues { it.value.jsonPrimitive.content }
                .orEmpty()
        return SessionMaterial(
            reply.str("upstream"),
            reply.str("studio"),
            meta?.str("authuser")?.toIntOrNull() ?: a.authUser,
            reply.str("agent"),
            meta?.str("apiKey")?.ifBlank { null } ?: siteKey,
            headers,
        )
    }

    private fun requireLive(a: Account) {
        if (!state.matches(a) || isEditing(a.id)) throw GatewayFailure(409, "账号已变更，请重试。")
    }

    override suspend fun material(account: Account): SessionMaterial {
        requireLive(account)
        val reply = session(account).exchange(command("material"))
        rememberIdentity(account, reply)
        return materialOf(account, reply)
    }

    private suspend fun rememberIdentity(account: Account, reply: JsonObject) {
        if (account.email.isNotBlank()) return
        val meta = reply["meta"] as? JsonObject ?: return
        if (meta.str("authuser").toIntOrNull() != account.authUser) return
        try {
            state.fillMissingEmail(account, meta.str("email"))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Optional display metadata must never break a model request.
        }
    }

    suspend fun refreshEmail(account: Account) {
        requireLive(account)
        require(editing.add(account.id)) { "请先完成当前账号操作。" }
        try {
            require(state.matches(account)) { "账号已更改，请重试。" }
            val reply =
                session(account).exchange(command("profile") { put("index", account.authUser) })
            state.fillMissingEmail(account, reply.str("email"))
            require(state.matches(account) && !state.account(account.id)?.email.isNullOrBlank()) {
                "未能确认邮箱。请检查网络或重新登录此账号。"
            }
        } finally {
            editing.remove(account.id)
        }
    }

    override suspend fun sign(
        account: Account,
        digest: String,
        reload: Boolean,
        promptSample: String,
    ): SignedRequest {
        requireLive(account)
        val reply =
            session(account)
                .exchange(
                    command("sign") {
                        put("url", Playground.chatUrl(account.authUser))
                        put("digest", digest)
                        put("reload", reload)
                    }
                )
        requireLive(account)
        val proof =
            (reply["meta"] as? JsonObject)?.str("proof")?.takeIf { it.startsWith("!") }
                ?: throw GatewayFailure(502, "AI Studio 会话未就绪。")
        rememberIdentity(account, reply)
        return SignedRequest(proof, materialOf(account, reply))
    }

    private suspend fun seed(web: WebSession, rows: List<CookieSeed>, remember: Boolean) {
        if (rows.isNotEmpty())
            web.exchange(
                command("seed") {
                    put("rows", codec.encodeToJsonElement(rows))
                    put("remember", remember)
                }
            )
    }

    override suspend fun acceptCookies(account: Account, url: String, headers: List<String>) {
        if (headers.isEmpty() || !state.matches(account)) return
        seed(session(account), AccountCookieJar.accept(emptyList(), url, headers), false)
    }

    suspend fun enroll(
        previous: Account?,
        name: String,
        pasted: String?,
        cancel: (String) -> Unit,
    ): String {
        val base = previous ?: Account()
        check(editing.add(base.id)) { "这个账号正在编辑。" }
        val a =
            base
                .replaceLogin(true)
                .copy(
                    profileId = UUID.randomUUID().toString(),
                    label = name.trim().ifBlank { base.label },
                )
        var committed = false
        try {
            cancel(base.id)
            val rows = pasted?.let { CookieImport.parse(it) }
            val web = session(a)
            if (rows != null) seed(web, rows, true)
            val reply = web.exchange(command(if (rows == null) "login" else "material"))
            val auth = materialOf(a, reply)
            require(auth.hasLogin) { "未检测到有效登录，请重新登录。" }
            val email = accountEmail((reply["meta"] as? JsonObject)?.str("email").orEmpty())
            val updated = a.copy(email = email, authUser = auth.authUser)
            state.update { prefs ->
                if (previous == null) prefs.copy(accounts = prefs.accounts + updated)
                else {
                    require(
                        prefs.accounts.any { it.id == base.id && it.revision == base.revision }
                    ) {
                        "账号已变更。"
                    }
                    prefs.copy(
                        accounts = prefs.accounts.map { if (it.id == base.id) updated else it },
                        pendingProfileDeletes = prefs.pendingProfileDeletes + base.profileId,
                    )
                }
            }
            committed = true
            if (previous != null) prune()
            return updated.id
        } finally {
            editing.remove(base.id)
            if (!committed) discard(a.profileId)
        }
    }

    suspend fun remove(a: Account, cancel: (String) -> Unit) {
        check(editing.add(a.id)) { "请先关闭登录窗口。" }
        try {
            cancel(a.id)
            state.update { p ->
                require(p.accounts.any { it.id == a.id && it.revision == a.revision })
                p.copy(
                    accounts = p.accounts.filterNot { it.id == a.id },
                    pendingProfileDeletes = p.pendingProfileDeletes + a.profileId,
                )
            }
            prune()
        } finally {
            editing.remove(a.id)
        }
    }

    private fun discard(id: String): Boolean {
        sessions.remove(id)?.close()
        val target = profiles.resolve(UUID.fromString(id).toString())
        if (target.canonicalFile.parentFile != profiles.canonicalFile) return false
        if (!target.exists()) return true
        // Never follow links out of the app-owned profile.
        return runCatching {
                Files.walk(target.toPath()).use { paths ->
                    paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
                }
            }
            .isSuccess
    }

    suspend fun prune() {
        val ids =
            state.snapshot.pendingProfileDeletes.filter { id ->
                state.snapshot.accounts.none { it.profileId == id } && discard(id)
            }
        if (ids.isNotEmpty())
            state.update { it.copy(pendingProfileDeletes = it.pendingProfileDeletes - ids.toSet()) }
    }

    fun release() {
        sessions.keys.toList().forEach { sessions.remove(it)?.close() }
    }

    override fun close() = release()
}
