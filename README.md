# GGGateway Windows

Windows 10 / 11 x64 桌面网关，支持 OpenAI 和 Gemini 接口、本机访问、局域网及 Cloudflare Tunnel。可独立运行，无需连接手机。

**[Windows v0.1.6](https://github.com/WLY-666/GGGateway/releases/tag/v0.1.6)**　[下载安装版](https://github.com/WLY-666/GGGateway/releases/download/v0.1.6/GGGateway-Windows-x64-Setup.exe)　·　[下载免安装版](https://github.com/WLY-666/GGGateway/releases/download/v0.1.6/GGGateway-Windows-x64-Portable.zip)　·　[SHA-256 校验文件](https://github.com/WLY-666/GGGateway/releases/download/v0.1.6/SHA256SUMS.txt)　·　[更新日志](CHANGELOG.md)

![Windows 桌面概览](docs/overview.png)

## v0.1.6 更新亮点

- **显示与鼠标响应**　自动缩放跟随 Windows，窗口还原时保留正常尺寸。滚轮、导航和悬停高亮响应更直接。按 `Ctrl + 0` 可重置缩放。
- **调用记录**　修复悬停时的白边和多余分隔线。流式请求只需更新可见的计时和 Token 单元格，减少整张列表的重复计算。
- **登录与邮箱**　改进两步验证后的自动返回。已有账号如缺少邮箱，点击「未获取邮箱 · 点击刷新」即可尝试补全。

[查看 v0.1.4 至 v0.1.6 分版本更新日志](CHANGELOG.md)

![深色模式调用详情，使用演示数据](docs/details.png)

## 安装与启动

- 安装版运行 `GGGateway-Windows-x64-Setup.exe`，使用开始菜单或桌面快捷方式启动。安装包尚未进行代码签名。
- 免安装版把 `GGGateway-Windows-x64-Portable.zip` 完整解压，打开 `GGGateway\GGGateway.exe`。请保留同级的 app 和 runtime 文件夹。两个版本均附带 `app\Windows.md` 使用说明和 `app\CHANGELOG.md` 更新日志。
- 两种版本均内置 Java 21，共用当前 Windows 用户的本地数据。登录组件需要 .NET Framework 4.8 和 [Microsoft Edge WebView2 Runtime](https://developer.microsoft.com/microsoft-edge/webview2/)。旧版 Windows 10 可能需要单独安装。
- 支持托盘时，关闭主窗口会让应用继续在后台运行。双击托盘图标恢复窗口。可从托盘菜单或「设置 → 关于」退出。更新前请先退出旧版。
- 右键托盘图标可显示主窗口、启停网关或退出。使用 [Windows 原生 Unicode 菜单](https://learn.microsoft.com/zh-cn/windows/win32/api/winuser/nf-winuser-appendmenuw)显示中文。旧版右键菜单如果显示方框，最后一项是退出。

## 显示和缩放

默认跟随 Windows 显示缩放，并根据可用工作区选择起始窗口大小。可以在「设置 → 通用 → 界面缩放」选用自动或 80% 至 200% 的固定档位。应用内缩放只影响主窗口。登录窗口使用 Windows 的[按显示器 DPI 缩放](https://learn.microsoft.com/zh-cn/dotnet/desktop/winforms/high-dpi-support-in-windows-forms)。

| 快捷键 | 操作 |
| --- | --- |
| Ctrl 加 + 或 = | 放大一档 |
| Ctrl 加 − | 缩小一档 |
| Ctrl 加 0 | 恢复自动缩放 |

数字小键盘的加、减和 0 也可用。小窗口会收紧导航和间距，并在必要时暂时降低显示比例。放大窗口即可恢复所选比例。正常退出会把窗口大小、最大化状态和缩放偏好写入 `%LOCALAPPDATA%\GGGateway\desktop.json`。独立的账号配置文件保持不变。

## 第一次使用

1. 在「概览」选择「添加账号 → 网页登录」，在弹出的独立窗口登录自己的 Google 账号。完成 Google 验证并识别到邮箱后，窗口会自动返回。若页面仍停留，请点击「完成登录」，无需进入 AI Studio。Google 要求两步验证时，请先完成验证。也可自行导入本人已有的 Cookie。请勿把登录信息发给他人。
2. 点击 Base URL 右侧的星形播放按钮启动服务。再次点击可停止。右上角显示服务状态。模型目录可以复制模型 ID。
3. 在对话客户端选择协议并填入下表中的地址，复制概览页的 API Key。使用自定义端口时以应用显示为准。
4. 选择一个可用模型并完成一次对话。在「记录」检查响应状态与耗时。获取模型列表本身不能证明登录或对话成功。

| 协议 | Base URL | 对话路径 |
| --- | --- | --- |
| OpenAI | `http://127.0.0.1:18080/v1` | `/v1/chat/completions` |
| Gemini | `http://127.0.0.1:18080` | `/v1beta/models/{model}:generateContent` 或 `:streamGenerateContent` |

## 工作区

- **概览** 左侧显示服务地址、端口、密钥和用量，右侧管理账号池与远程接入。下方表格可点击查看调用详情。
- **账号** 可切换粘性或轮询调度，拖动序号或用排序按钮调整顺位。重新登录同一个账号条目会延续用量统计。不同账号请分别添加。配额按太平洋时间的自然日统计，剩余次数是本机估算。
- **记录** 可检索调用、请求与响应和本次运行日志。请求与响应留存默认关闭。开启后可能在本机保存敏感对话内容。
- **设置** 提供服务接入、后台运行、重试、配额上限、数据留存和外观选项。修改网络设置后点击保存，运行中的网关将重启。

账号和记录列表只加载可见区域附近的行。三个页面共用本周期的统计，搜索与分组在后台运行。最小化或收起到托盘后，界面暂停倒计时与记录列表更新，已启动的网关照常运行。

首次启动只开放本机。需要其他设备调用时，在「设置 → 服务与接入」中单独启用局域网或 Cloudflare Tunnel。局域网使用明文 HTTP，只在可信网络中启用。公网接入需要自备 Cloudflare Named Tunnel 并将其域名指向本机监听地址。两种远程接入都需要 API Key。不要公开密钥或 Tunnel Token。

## 账号数据与限制

配置保存在 `%LOCALAPPDATA%\GGGateway`，由 Windows DPAPI 保护。各账号使用独立的 WebView2 数据目录，记录和日志单独保存在该用户目录下。免安装版不会把登录数据保存到 ZIP 所在目录。不要分享或提交本地数据目录。

保存账号只检查独立登录窗口中的 Google 登录状态。实际获取模型与对话仍需该账号具备 AI Studio 使用权限。网关运行时会在保存后单独刷新该账号的模型目录。

Windows 版使用原项目的完整网页模式。Google 可能限制内嵌登录。系统浏览器入口打开 Google 账号页，目前没有将外部浏览器授权自动交回本应用的流程。若内置登录不成功，可以选择自行导入已有登录状态。登录或调用受限时请检查账号权限、网络和运行日志。

登录窗口提供「重新打开登录页」和「用默认浏览器打开」。遇到超时或跳转受限时，账号资料目录下的 `login-navigation.log` 只记录时间与固定事件类别。

## 从源码构建

请在 Windows x64 上从完整仓库构建。构建使用 Gradle Wrapper、JDK 21 或 24、.NET SDK 和 WiX 3.14。使用 x64 OpenJDK 21 打包，将 WiX 的 candle.exe 和 light.exe 所在目录加入 PATH。无需 Android SDK。

```powershell
dotnet build .\WebHost -c Release
.\gradlew.bat test
.\package.ps1 -Jdk 'C:\Tools\jdk-21' -Destination '.\outputs'
```

只要应用目录时添加 `-ImageOnly`。使用 `build\last-image.txt` 定位生成的目录。桌面客户端、网关核心与资源位于 `src/main`。WebHost 通过子进程管道与本机客户端通信。

## 验证范围

在 Windows 11 x64 上完成启动、窗口导航、网关启停和无效密钥拒绝检查。独立测试覆盖加密配置、IPv4 访问控制、服务重启和两个隔离的 WebView2 测试配置。当前机器的 IPv6 回环连接被系统拒绝，测试会在系统拒绝连接时跳过对应的 `::1` 用例。

登录回归测试使用独立 WebView2 空白页与模拟数据，覆盖未登录、已登录和登录失效三种状态。托盘测试检查菜单项中文、状态切换、显示主窗口回调及退出后图标清理。未使用个人账号自动登录。

桌面测试可单独运行 `gradlew.bat test --tests "com.gggateway.desktop.*"`。测试用合成数据验证 100 个账号和 1 万条记录的统计、检索与排序，使用离屏渲染检查小窗口、明暗主题、100% 至 200% 的不同像素密度及滚轮输入。预览图位于 `build\previews`。上述渲染测试未覆盖不同物理显示器之间拖动窗口的情况。

Windows 10 实机、完整安装及卸载流程、真实 Google 账号的流式与非流式对话、跨设备局域网调用和真实公网隧道仍需验证。未配置真实隧道时，现有隧道测试不会发起真实公网对话。

本项目基于 [GoldenglowMeow/GGGateway](https://github.com/GoldenglowMeow/GGGateway) 移植，主分支仅维护 Windows 版，沿用 [AGPL-3.0 许可](LICENSE)。
