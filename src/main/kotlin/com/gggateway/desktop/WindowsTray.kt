package com.gggateway.desktop

import androidx.compose.runtime.*
import com.gggateway.gateway.GatewayPhase
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.BaseTSD.ULONG_PTR
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.*
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Image
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent

internal val LocalTrayAvailable = compositionLocalOf { SystemTray.isSupported() }

// AWT's owner-drawn PopupMenu can display empty squares for CJK labels on Windows.
// Let the shell draw UTF-16 labels using the system menu font instead.
private interface MenuApi : StdCallLibrary {
    fun CreatePopupMenu(): HMENU?

    fun AppendMenuW(menu: HMENU, flags: Int, id: ULONG_PTR, text: WString?): Boolean

    fun TrackPopupMenu(
        menu: HMENU,
        flags: Int,
        x: Int,
        y: Int,
        reserved: Int,
        owner: HWND,
        rect: Pointer?,
    ): Int

    fun DestroyMenu(menu: HMENU): Boolean
}

internal object WindowsMenu {
    const val SHOW = 1
    const val TOGGLE = 2
    const val EXIT = 3
    private const val MF_SEPARATOR = 0x0800
    private const val TPM_RIGHTBUTTON = 0x0002
    private const val TPM_RETURNCMD = 0x0100
    private const val TPM_NONOTIFY = 0x0080
    private const val WS_EX_TOOLWINDOW = 0x80
    private val api: MenuApi by lazy { Native.load("user32", MenuApi::class.java) }

    fun <T> withMenu(phase: GatewayPhase, block: (HMENU) -> T): T {
        val menu = checkNotNull(api.CreatePopupMenu())
        try {
            fun item(id: Int, text: String) {
                check(api.AppendMenuW(menu, 0, ULONG_PTR(id.toLong()), WString(text)))
            }
            item(SHOW, "显示主窗口")
            item(
                TOGGLE,
                when (phase) {
                    GatewayPhase.STOPPED -> "启动网关"
                    GatewayPhase.STARTING -> "取消启动"
                    GatewayPhase.RUNNING -> "停止网关"
                },
            )
            check(api.AppendMenuW(menu, MF_SEPARATOR, ULONG_PTR(0L), null))
            item(EXIT, "退出 GGGateway")
            return block(menu)
        } finally {
            api.DestroyMenu(menu)
        }
    }

    fun popup(phase: GatewayPhase): Int =
        withMenu(phase) { menu ->
            val user = User32.INSTANCE
            val point = POINT()
            if (!user.GetCursorPos(point)) return@withMenu 0
            // TrackPopupMenu requires a window on this thread. AWT's HWND lives on
            // the toolkit thread and can only be the parent of our temporary owner.
            val pid = IntByReference()
            val foreground =
                user.GetForegroundWindow()?.takeIf {
                    user.GetWindowThreadProcessId(it, pid) != 0 &&
                        pid.value.toLong() == ProcessHandle.current().pid()
                }
            val owner =
                user.CreateWindowEx(
                    WS_EX_TOOLWINDOW,
                    "STATIC",
                    "",
                    WinUser.WS_POPUP,
                    0,
                    0,
                    0,
                    0,
                    foreground,
                    null,
                    null,
                    null,
                ) ?: return@withMenu 0
            try {
                if (foreground == null) user.SetForegroundWindow(owner)
                val command =
                    api.TrackPopupMenu(
                        menu,
                        TPM_RETURNCMD or TPM_NONOTIFY or TPM_RIGHTBUTTON,
                        point.x,
                        point.y,
                        0,
                        owner,
                        null,
                    )
                user.PostMessage(owner, 0, WPARAM(0L), LPARAM(0L))
                command
            } finally {
                user.DestroyWindow(owner)
            }
        }
}

@Composable
internal fun desktopTray(
    image: Image,
    phase: GatewayPhase,
    show: () -> Unit,
    toggle: () -> Unit,
    quit: () -> Unit,
): Boolean {
    if (!SystemTray.isSupported()) return false
    val icon = remember(image) { TrayIcon(image, "GGGateway").apply { isImageAutoSize = true } }
    var registered by remember { mutableStateOf(false) }
    val latestPhase by rememberUpdatedState(phase)
    val onShow by rememberUpdatedState(show)
    val onToggle by rememberUpdatedState(toggle)
    val onQuit by rememberUpdatedState(quit)
    DisposableEffect(icon) {
        val tray = SystemTray.getSystemTray()
        val action = java.awt.event.ActionListener { onShow() }
        val mouse =
            object : MouseAdapter() {
                override fun mouseReleased(event: MouseEvent) {
                    if (event.button != MouseEvent.BUTTON3 && !event.isPopupTrigger) return
                    val selectedFor = latestPhase
                    val id =
                        runCatching { WindowsMenu.popup(selectedFor) }
                            .getOrElse {
                                onShow()
                                return
                            }
                    when (id) {
                        WindowsMenu.SHOW -> onShow()
                        WindowsMenu.TOGGLE -> if (selectedFor == latestPhase) onToggle()
                        WindowsMenu.EXIT -> onQuit()
                    }
                }
            }
        icon.addActionListener(action)
        icon.addMouseListener(mouse)
        registered = runCatching { tray.add(icon) }.isSuccess
        onDispose {
            tray.remove(icon)
            icon.removeMouseListener(mouse)
            icon.removeActionListener(action)
        }
    }
    SideEffect {
        icon.toolTip =
            "GGGateway · " +
                when (phase) {
                    GatewayPhase.RUNNING -> "运行中"
                    GatewayPhase.STARTING -> "启动中"
                    GatewayPhase.STOPPED -> "待机"
                }
    }
    return registered
}
