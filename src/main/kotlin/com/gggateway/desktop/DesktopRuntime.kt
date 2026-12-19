package com.gggateway.desktop

import com.gggateway.gateway.*
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun lanAddresses() =
    runCatching {
            NetworkInterface.getNetworkInterfaces()
                .toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .map { it.hostAddress }
                .filter(::isPrivateLanIPv4)
                .distinct()
        }
        .getOrDefault(emptyList())

class DesktopRuntime(val root: File, host: File) : AutoCloseable {
    private val file = SettingsFile(root)
    val state = GatewayState(file.read()) { withContext(Dispatchers.IO) { file.save(it) } }
    private val config
        get() = state.snapshot.config

    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val logs = RuntimeLogStore(root.resolve("logs"), { config }, scope)
    val calls = InvocationStore(root.resolve("calls")) { config }
    val quotas = ModelQuotaStore(root.resolve("quota.json"))
    val captures = RawTrafficStore(root.resolve("captures")) { config }
    val web = DesktopSessions(state, root, host)
    val client =
        PlaygroundClient(
            state,
            web,
            logs,
            captures,
            onRegionPaused = { reason -> state.update { it.copy(regionPause = reason) } },
        )
    val server = LocalGateway(state, client, calls, logs, captures)
    val tunnel =
        CloudflareTunnelClient(
            { server.boundPort },
            { config.apiKey },
            server.tunnelOriginToken,
            logs,
            clientArch = "windows_amd64",
        )
    val notice = MutableStateFlow("")
    private val releases = ReleaseUpdates.create("WLY-666/GGGateway", APP_VERSION.removePrefix("v"))
    internal val updates =
        ReleaseUpdateCoordinator(
            releases,
            store =
                DesktopUpdateStore(root.resolve("updates.properties")) {
                    notice.value = "更新偏好未能保存，请检查本地数据目录的写入权限。"
                },
        )
    internal val installer = releases?.let { WindowsInstaller(root.resolve("updates"), it) }
    val addresses = MutableStateFlow(lanAddresses())
    val day = MutableStateFlow(QuotaDay.key())
    internal val cycle = cycleIndex()
    val busy = MutableStateFlow(false)
    private val transitions = Mutex()

    init {
        perform {
            web.prune()
            captures.load()
            calls.prune()
            state.pruneExpiredCooldowns()
        }
        logs.log("Windows", "桌面客户端已就绪")
        scope.launch {
            var last = Instant.now()
            while (isActive) {
                delay(8000)
                val now = Instant.now()
                val current = lanAddresses()
                if (
                    (addresses.value != current || now.epochSecond - last.epochSecond > 35) &&
                        server.boundPort != null &&
                        config.cloudflareTunnelEnabled
                )
                    tunnel.triggerReconnect()
                addresses.value = current
                day.value = QuotaDay.key(now)
                last = now
            }
        }
    }

    fun perform(success: String = "", task: suspend () -> Unit) =
        scope.launch {
            try {
                task()
                if (success.isNotEmpty()) notice.value = success
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason =
                    when (e) {
                        is java.net.BindException -> "端口被占用，请更换端口。"
                        is GatewayFailure,
                        is IllegalArgumentException,
                        is IllegalStateException,
                        is QuotaImportException -> e.message
                        else -> "操作失败（${e.javaClass.simpleName}），请检查配置和日志。"
                    }
                notice.value = DiagnosticRedaction.sanitize(reason ?: "操作失败。").take(220)
                logs.log("Windows", notice.value, LogLevel.WARN)
            }
        }

    private suspend fun start() {
        server.start()
        if (config.cloudflareTunnelEnabled)
            tunnel.start(config.cloudflareTunnelToken, config.cloudflareTunnelConnections)
    }

    private suspend fun stop() {
        try {
            tunnel.stop()
        } finally {
            server.stop()
        }
    }

    private suspend fun change(block: suspend () -> Unit) =
        transitions.withLock {
            busy.value = true
            try {
                block()
            } finally {
                busy.value = false
            }
        }

    suspend fun toggle() = change { if (server.boundPort == null) start() else stop() }

    suspend fun apply(next: GatewayConfig) = change {
        require(next.port in GatewayConfig.PORT_RANGE) { "端口范围为 1025 至 65535。" }
        require(LocalApiKey.valid(next.apiKey)) { "请填写有效的 API Key，不要包含空格或中文。" }
        val normalized = next.normalized()
        require(!next.cloudflareTunnelEnabled || normalized.cloudflareTunnelEnabled) {
            "请填写有效的 Cloudflare Tunnel Token。"
        }
        val wasRunning = server.boundPort != null
        if (wasRunning) stop()
        state.update { it.copy(config = normalized) }
        if (wasRunning) start()
    }

    override fun close() {
        scope.cancel()
        runBlocking(Dispatchers.IO) {
            runCatching { transitions.withLock { stop() } }
            web.close()
        }
    }
}
