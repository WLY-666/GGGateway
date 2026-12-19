package com.gggateway.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gggateway.gateway.ReleaseUpdateCoordinator
import com.gggateway.gateway.ReleaseUpdateCoordinator.Status
import com.gggateway.gateway.UpdatePreferenceStore
import com.gggateway.gateway.atomicReplace
import java.io.File
import java.util.Properties
import kotlinx.coroutines.*

internal class DesktopUpdateStore(private val file: File, private val onFailure: () -> Unit = {}) :
    UpdatePreferenceStore {
    private val values =
        Properties().apply {
            if (file.isFile)
                runCatching { file.inputStream().use { load(it) } }
                    .onFailure {
                        clear()
                        onFailure()
                    }
        }

    private fun save(key: String, value: String) {
        values.setProperty(key, value)
        runCatching {
                val temp = file.resolveSibling(file.name + ".tmp")
                temp.outputStream().use { values.store(it, null) }
                atomicReplace(temp, file)
            }
            .onFailure { onFailure() }
    }

    override fun getAutoCheck(defaultValue: Boolean) =
        values.getProperty("auto")?.toBooleanStrictOrNull() ?: defaultValue

    override fun setAutoCheck(enabled: Boolean) = save("auto", enabled.toString())

    override fun getLastCheckMillis(repository: String) =
        values.getProperty("$repository.last")?.toLongOrNull() ?: 0L

    override fun setLastCheckMillis(repository: String, millis: Long) =
        save("$repository.last", millis.toString())

    override fun getCachedVersion(repository: String): String? =
        values.getProperty("$repository.cached")

    override fun setCachedVersion(repository: String, version: String) =
        save("$repository.cached", version)

    override fun getSkippedVersion(repository: String): String? =
        values.getProperty("$repository.skipped")

    override fun setSkippedVersion(repository: String, version: String) =
        save("$repository.skipped", version)

    override fun clear() {
        values.clear()
        if (file.exists() && !file.delete()) onFailure()
    }
}

@Composable
internal fun UpdateSettings(updates: ReleaseUpdateCoordinator) {
    if (!updates.isEnabled) return
    val automatic by updates.autoCheckEnabled.collectAsState()
    val status by updates.status.collectAsState()
    val scope = rememberCoroutineScope()
    Panel {
        Lead("版本更新")
        SwitchLine("自动检查更新", automatic) {
            if (updates.setAutoCheckEnabled(it)) scope.launch { updates.check() }
        }
        if (automatic) Hint("每天检查一次，下载和安装前会询问。")
        HorizontalDivider()
        val current = status
        val message =
            when (current) {
                Status.Idle -> null
                Status.Checking -> "正在检查更新…"
                Status.Current -> "已是最新版本"
                Status.Failed -> "检查失败，请检查网络连接后重试。"
                is Status.Available ->
                    "可更新至 v${current.version}" +
                        (if (current.skipped) "（已跳过提醒）" else "") +
                        (if (current.checkFailed) " · 检查失败，显示上次结果" else "")
            }
        if (message != null) Hint(message)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(
                { scope.launch { updates.check(manual = true) } },
                enabled = status != Status.Checking,
            ) {
                Text("检查更新")
            }
            if (status is Status.Available) Button(updates::showAvailable) { Text("查看更新") }
        }
    }
}

@Composable
internal fun UpdateDialog(rt: DesktopRuntime, quit: () -> Unit) {
    val updates = rt.updates
    val installer = rt.installer ?: return
    val active by updates.activePrompt.collectAsState()
    val prompt = active ?: return
    val scope = rememberCoroutineScope()
    var task by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableIntStateOf(-1) }
    var prepared by remember { mutableStateOf<PreparedInstaller?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val ready = prepared
    val busy = task != null
    val starting = ready != null && busy

    fun dismiss() {
        if (starting) return
        task?.cancel()
        ready?.file?.delete()
        updates.ignoreForSession(prompt.version)
    }

    fun proceed() {
        if (task != null) return
        error = null
        progress = -1
        task =
            scope.launch {
                try {
                    if (ready == null) {
                        prepared = installer.download(prompt.version) { progress = it }
                    } else {
                        ready.launch()
                        quit()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ready?.file?.delete()
                    prepared = null
                    error =
                        (e as? InstallerError)?.message
                            ?: if (ready != null) "无法启动安装程序，请检查系统权限或从发布页手动安装。"
                            else "下载失败，请检查网络连接与可用磁盘空间后重试。"
                } finally {
                    task = null
                }
            }
    }

    if (!LocalForeground.current) return
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = {
            Text(if (ready == null) "发现新版本 v${prompt.version}" else "v${prompt.version} 已下载")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("当前版本 v${prompt.installedVersion}  →  v${prompt.version}")
                when {
                    starting -> Text("正在复核并启动安装程序…")
                    busy -> {
                        if (progress < 0) {
                            Hint("正在获取安装包信息…")
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else {
                            Hint("正在下载 Windows x64 安装包  $progress%")
                            LinearProgressIndicator(
                                progress = { progress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    ready != null -> {
                        Text("SHA-256 校验通过。安装时将退出 GGGateway 并中断正在进行的请求，请先保存工作。")
                        Hint("按 Windows 安装向导完成升级，再从开始菜单打开新版。")
                    }
                    else -> {
                        Text("从 GitHub 下载 Windows x64 安装包，校验通过后再确认安装。")
                        error?.let { Text(it, color = red) }
                        Tiny("查看发布说明") {
                            rt.perform {
                                java.awt.Desktop.getDesktop().browse(java.net.URI(prompt.url))
                            }
                        }
                    }
                }
                if (!busy) Hint("免安装版也会启动安装向导，原免安装目录保持不变。")
            }
        },
        confirmButton = {
            if (!busy)
                Button(::proceed) {
                    Text(if (ready != null) "退出并安装" else if (error != null) "重新下载" else "下载更新")
                }
        },
        dismissButton = {
            if (!starting)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!busy && ready == null) Tiny("跳过此版本") { updates.skip(prompt.version) }
                    Tiny(if (busy) "取消下载" else if (ready != null) "放弃安装" else "稍后") { dismiss() }
                }
        },
    )
}
