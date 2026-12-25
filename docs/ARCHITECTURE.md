# NetBox KMP 架构

## 1. 分层

```text
UI (Compose Multiplatform)
        |
AppState -> NetBoxBackend (expect/actual)
        |
        +-- AndroidBackend -> AndroidLocalBackend
        |                     +-- NetBoxVpnService
        |                     +-- LocalEasyTierManager
        |                     +-- Mihomo / EasyTier / yq native binaries
        |
        +-- IosBackend -> RemoteMihomoClient
                              +-- Mihomo external-controller HTTP API
```

共享层不直接依赖 Android `Context` 或 Java API。平台差异通过以下抽象隔离：

- `PlatformBridge`：文件目录、剪贴板、文件选择、分享、VPN 权限、时区、应用列表等。
- `NetBoxBackend`：运行状态、配置、订阅、备份、日志、AI 数据源等统一契约。
- `DashboardWebView`：Android WebView / iOS WKWebView。

## 2. 共享存储

- `AppFile`：基于 Okio，替代共享层中的 `java.io.File`。
- `JSONObject` / `JSONArray`：基于 kotlinx.serialization 的 org.json 兼容层。
- `TimeFormat`：纯 Kotlin 日期格式化与 civil date 转换。
- `NetworkPrefs`：基于 `netbox_prefs.json` 的跨平台键值存储。
- `CommonStore`：配置、EasyTier TOML、日志、订阅下载与 JSON 备份。

Android 本地内核继续使用应用私有目录与 `java.io.File`，由 `AndroidLocalBackend` 封装，不泄漏到 commonMain。

## 3. Android 后端

Android 端保留免 Root 的标准模式：

- `NetBoxVpnService` 建立 `VpnService`  Tun，并将流量交给 hev-socks5-tunnel。
- `AndroidLocalBackend` 管理 Mihomo / EasyTier 进程、运行时配置、分流列表与开机自启。
- `MihomoTileService` / `EasyTierTileService` 提供快捷设置磁贴。
- `BootReceiver` 在开机后按用户设置启动内核。

明确不包含：

- libsu / RootShell / RootBackend
- KernelSU、APatch、Magisk 模块安装
- TunHotspot、vpnhotspotd、HotspotTileService
- Root 专用 boot 分区与模块打包逻辑

## 4. iOS 后端

iOS 沙盒禁止执行 Linux ELF 二进制，也不能像 Android 那样启动子进程，因此本地 Mihomo 通过 Network Extension 内嵌运行：

```text
SwiftUI App (KMP Compose)
  └─ IosHostApi (Swift 实现)
       └─ VPNManager (NETunnelProviderManager)
            └─ NetBoxTunnel (NEPacketTunnelProvider)
                 ├─ utun fd 查找（getsockopt SYSPROTO_CONTROL）
                 ├─ setTunnelNetworkSettings（Mihomo 模式：默认路由 + DNS 198.18.0.2；EasyTier-only 模式：仅 EasyTier 网段路由）
                 ├─ EasyTierCore.xcframework（官方 easytier-ios 静态库，no_tun + 本地 SOCKS5）
                 └─ MihomoCore.xcframework（gomobile 构建，mihomo v1.19.36）
                      └─ 读取共享 App Group 内的 config.yaml / GEO / dashboard
```

- `MihomoCore.xcframework` 由 `scripts/ios/build-mihomo-core.sh` 在 macOS 上用 gomobile 构建，Go 桥接源码位于 `iosApp/Go/mihomo-bridge`。
- Go 桥接在应用配置前合并 `tun.enable=true`、`stack=gvisor`、`file-descriptor=<utun fd>`、`auto-route=false`、`auto-detect-interface=false`、`dns-hijack=198.18.0.2:53`，并强制关闭 `geo-auto-update`。
- 主 App 与扩展通过 App Group（默认 `group.com.netbox.app`）共享配置、GEO、dashboard 与日志。
- `IosBackend` 可在「本地隧道」与「远端控制器」之间切换；本地模式通过 `IosHostApi` 调用 Swift `VPNManager`，远端模式使用 `RemoteMihomoClient`。
- EasyTier 通过 `scripts/ios/build-easytier-core.sh` 构建 `EasyTierCore.xcframework`（官方 `easytier-contrib/easytier-ios`），在同一个扩展内以 `flags.no_tun = true` + `socks5_proxy = socks5://127.0.0.1:<port>` 运行；`IosEasyTier` 负责生成运行时 TOML 与 `easytier_manifest.json`，Go 桥接在 Mihomo 运行时配置中注入 `NetBox-EasyTier` SOCKS5 代理以及 `IP-CIDR` / `DOMAIN-SUFFIX` 规则（与 Android 的注入逻辑一致）。
- EasyTier 有两种模式：Mihomo 全局模式（默认路由，规则把 EasyTier 网段导向本地 SOCKS5）与 EasyTier 独立组网模式（Mihomo 仅作为 TUN 前端，只接管 EasyTier 网段，未启动用户 Mihomo 配置）。扩展通过 `easytier.status / peers / routes / cidrs` provider message 向 App 提供状态、节点与路由。
- iOS 不支持 EasyTier 被动模式（config-server）与按应用分流。

> iOS 的 `NEPacketTunnelProvider` 需要付费开发者账号与 Network Extensions / App Groups entitlements，签名由使用方负责。

## 5. 网络与面板

- 共享网络请求使用 Ktor 3.4.5（commonMain 可用）。
- Android 本地后端继续使用 OkHttp 4.12（仅 androidMain）。
- Zashboard 离线资源打包为 `assets/dashboard.zip`，Android 与 iOS 均通过平台 WebView 加载。
- iOS 通过 `NSAllowsLocalNetworking` 与本地网络权限说明访问局域网控制器。

## 6. 构建边界

- Android：`assembleRelease` 已验证通过，APK 内含 arm64 内核、hev 原生库、GEO 与 Zashboard。
- iOS：KMP `iosSimulatorArm64` / `iosArm64` Kotlin 目标可在本地验证；`MihomoCore.xcframework` 与 Swift / Xcode 构建需在 macOS 上完成，最终签名、真机与 TestFlight 由使用方执行。
