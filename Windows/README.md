# GGGateway Windows x64 预览版

在 Windows 10 或 11 x64 上独立运行的桌面网关。目标是保留 Android 版的品牌、操作和配色，并让宽屏显示更多信息。无需连接手机。此版本尚未通过真实账号对话和公网隧道验收。

## 安装与启动

- 安装版运行 `GGGateway-Windows-x64-Setup.exe`，使用开始菜单或桌面快捷方式启动。安装包尚未进行代码签名。
- 免安装版把 `GGGateway-Windows-x64-Portable.zip` 完整解压，打开 `GGGateway\GGGateway.exe`。请保留同级的 app 和 runtime 文件夹。
- 两种版本均内置 Java 21，共用当前 Windows 用户的本地数据。登录组件需要 .NET Framework 4.8 和 [Microsoft Edge WebView2 Runtime](https://developer.microsoft.com/microsoft-edge/webview2/)。旧版 Windows 10 可能需要单独安装。
- 支持托盘时，关闭主窗口会让应用继续在后台运行。双击托盘图标恢复窗口。可从托盘菜单或「设置 → 关于」退出。更新前请先退出旧版。

## 第一次使用

1. 在「概览」选择「添加账号」，用独立窗口登录自己的 Google 账号。确认已进入 AI Studio 后，点击窗口顶部的「完成登录」。也可自行导入本人已有的 Cookie。请勿把登录信息发给他人。
2. 点击 Base URL 右侧的星形播放按钮启动服务。再次点击可停止。右上角显示服务状态。模型目录可以复制模型 ID。
3. 在对话客户端选择协议并填入下表中的地址，复制概览页的 API Key。使用自定义端口时以应用显示为准。
4. 选择一个可用模型并完成一次对话。在「记录」检查响应状态与耗时。获取模型列表本身不能证明登录或对话成功。

| 协议 | Base URL | 对话路径 |
| --- | --- | --- |
| OpenAI | `http://127.0.0.1:18080/v1` | `/v1/chat/completions` |
| Gemini | `http://127.0.0.1:18080` | `/v1beta/models/{model}:generateContent` 或 `:streamGenerateContent` |

## 工作区

- **概览** 左侧显示服务地址、端口、密钥和用量，右侧管理账号池与远程接入。下方表格可展开调用详情。
- **账号** 可切换粘性或轮询调度，拖动序号或用排序按钮调整顺位。重新登录同一个账号条目会延续用量统计。不同账号请分别添加。配额按太平洋时间的自然日统计，剩余次数是本机估算。
- **记录** 可检索调用、请求与响应和本次运行日志。请求与响应留存默认关闭。开启后可能在本机保存敏感对话内容。
- **设置** 提供服务接入、后台运行、重试、配额上限、数据留存和外观选项。修改网络设置后点击保存，运行中的网关将重启。

首次启动只开放本机。需要其他设备调用时，在「设置 → 服务与接入」中单独启用局域网或 Cloudflare Tunnel。局域网使用明文 HTTP，只在可信网络中启用。公网接入需要自备 Cloudflare Named Tunnel 并将其域名指向本机监听地址。两种远程接入都需要 API Key。不要公开密钥或 Tunnel Token。

## 账号数据与限制

配置保存在 `%LOCALAPPDATA%\GGGateway`，由 Windows DPAPI 保护。各账号使用独立的 WebView2 数据目录，记录和日志单独保存在该用户目录下。免安装版不会把登录数据保存到 ZIP 所在目录。不要分享或提交本地数据目录。

Windows 版使用原项目的完整网页模式。Google 可能限制内嵌登录。系统浏览器入口只能打开 AI Studio，目前没有将外部浏览器授权自动交回本应用的流程。若内置登录不成功，可以选择自行导入已有登录状态。登录或调用受限时请检查账号权限、网络和运行日志。

## 从源码构建

请在 Windows x64 上从完整仓库构建。构建使用 Gradle Wrapper、JDK 21 或 24、.NET SDK 和 WiX 3.14。使用 x64 OpenJDK 21 打包，将 WiX 的 candle.exe 和 light.exe 所在目录加入 PATH。无需 Android SDK。

```powershell
dotnet build .\Windows\WebHost -c Release
.\Windows\gradlew.bat -p Windows test
.\Windows\package.ps1 -Jdk 'C:\Tools\jdk-21' -Destination '.\outputs'
```

只要应用目录时添加 `-ImageOnly`。使用 `Windows\build\last-image.txt` 定位生成的目录。构建脚本复用 `Android/gateway`，直接从 Android 工程引入品牌图形、图标和主题，沿用 `shared` 资源。WebHost 通过子进程管道与本机客户端通信。

## 验证范围

在 Windows 11 x64 上完成启动、窗口导航、网关启停和无效密钥拒绝检查。独立测试覆盖加密配置、IPv4 访问控制、服务重启和两个隔离的 WebView2 测试配置。当前机器的 IPv6 回环连接被系统拒绝，原版涉及 `::1` 的一项测试失败。

Windows 10 实机、完整安装及卸载流程、真实 Google 账号的流式与非流式对话、跨设备局域网调用和真实公网隧道仍需验证。未配置真实隧道时，现有隧道测试不会发起真实公网对话。

代码沿用仓库的 AGPL-3.0 许可。
