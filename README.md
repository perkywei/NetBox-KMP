# NetBox KMP

> 本项目基于 [Atomseek/NetBox](https://github.com/Atomseek/NetBox) 修改而来。

基于 Kotlin Multiplatform + Compose Multiplatform 的 NetBox 跨平台工程。

- Android：免 Root 的 `VpnService` + `hev-socks5-tunnel` 本地隧道，内置 Mihomo / EasyTier 内核。
- iOS：`NEPacketTunnelProvider` Network Extension 内嵌 Mihomo（gomobile `MihomoCore.xcframework` + gVisor TUN）与 EasyTier（官方 `easytier-ios` 静态库，无 TUN + 本地 SOCKS5 并入 Mihomo 规则）；支持 Mihomo 全局模式与 EasyTier 独立组网模式，同时保留远端控制器模式。EasyTier 被动模式（config-server）暂不支持。
- 已移除：Root 功能、Root 模块、热点共享、TunHotspot、libsu、vpnhotspotd。
- EasyTier已经识别一个BUG，在启动后会显示暂无节点数据，实际上已经连上中继服务器。预计修复时间2027年1月。

> iOS 端需要 App Group（默认 `group.com.netbox.app`）在主 App 与 `NetBoxTunnel` 扩展之间共享配置、GEO、EasyTier 配置与日志。首次使用前需在 macOS 上构建 `MihomoCore.xcframework` 和 `EasyTierCore.xcframework`。
> 特别注意本项目仅提供IPA文件（未签名版），本项目不提供签名服务，该IPA不支持直接安装。

## 工程结构

```text
composeApp/src/commonMain  共享模型、存储、后端契约、AI 助手与 Compose UI
composeApp/src/androidMain Android VpnService、本地内核、平台桥接、WebView、QS 磁贴
composeApp/src/iosMain     iOS 平台桥接、WKWebView、远程控制器后端
iosApp                    SwiftUI 壳工程与 Xcode 配置
scripts                   资源准备与一次性迁移脚本
```

## 环境要求

### Android

- JDK 17
- Android SDK 36（Build Tools 35/36 均可）
- Windows / macOS / Linux 均可

本仓库附带 `gradlew`。首次构建前运行：

```powershell
# Windows PowerShell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
./scripts/build-netbox.ps1
```

脚本会下载并暂存：

- Mihomo、EasyTier、yq 的 Android arm64 二进制
- GEO 数据（geoip.metadb / geosite.dat / geoip.dat / country.mmdb）
- Zashboard 离线面板
- `hev-socks5-tunnel.aar`

然后构建：

```bash
./gradlew :composeApp:assembleRelease
```

产物：

```text
composeApp/build/outputs/apk/release/composeApp-release.apk
```

### iOS

需要 macOS + Xcode 16+、JDK 17、Go 1.25+、Rust 1.95（rustup，`rust-toolchain.toml` 可自动安装）。

1. 构建原生内核框架（首次或升级内核后执行一次）：

```bash
chmod +x scripts/ios/build-mihomo-core.sh scripts/ios/build-easytier-core.sh
./scripts/ios/build-mihomo-core.sh
./scripts/ios/build-easytier-core.sh
```

`build-mihomo-core.sh` 在 `iosApp/Framework/MihomoCore.xcframework` 生成 gomobile 静态框架；`build-easytier-core.sh` 拉取 EasyTier `v2.7.2` 源码（位于 `dist/easytier-ios/`），为真机与 Apple Silicon 模拟器编译 `easytier-ios` 静态库并生成 `iosApp/Framework/EasyTierCore.xcframework`。

2. 打开 Xcode 工程并配置签名 Team：

```bash
./gradlew :composeApp:embedAndSignAppleFrameworkForXcode
open iosApp/iosApp.xcodeproj
```

3. 确认两个 target 的 Bundle ID / App Group / Entitlements 与你的开发者账号一致（默认值）：

- App Bundle ID：`com.netbox.app`
- Extension Bundle ID：`com.netbox.app.tunnel`
- App Group：`group.com.netbox.app`
- 对应文件：`iosApp/Shared/Constants.swift`、`iosApp/iosApp/iosApp.entitlements`、`iosApp/PacketTunnel/PacketTunnel.entitlements`，以及 `iosApp/iosApp.xcodeproj/project.pbxproj` 中的 `PRODUCT_BUNDLE_IDENTIFIER`。

4. 选择 `iosApp` scheme 与真机，Build / Archive。运行后到 App「设置 → 运行模式」确认已开启“本地 Mihomo 隧道（TUN）”，然后在首页启动 Mihomo 并在系统弹窗授权 VPN。

当前 iOS targets：`iosArm64`、`iosSimulatorArm64`。miuix 0.8.8 未提供 `iosX64`，因此不支持 Intel Mac 模拟器。

### GitHub Actions 云端构建 iOS IPA

仓库包含 `.github/workflows/ios.yml`，可在 GitHub 免费提供的 macOS runner 上自动完成：

1. 安装 Go / Java 17 / Rust 1.95，构建 `MihomoCore.xcframework` 与 `EasyTierCore.xcframework`
2. 调用 Gradle 构建 KMP framework 并执行 `xcodebuild archive`
3. 将归档打包为未签名 IPA 并上传为 Actions artifact

触发方式：

- 在 GitHub 仓库的 **Actions → Build iOS IPA → Run workflow** 手动运行
- 或本地执行 `gh workflow run ios.yml --ref main`

构建完成后在对应 run 页面下载 `NetBox-unsigned-ipa` artifact。该 IPA **未签名**，需要自行使用 Apple 开发者证书、描述文件重签后才能安装到真机，签名要求见下一节。

## iOS 签名要求

NetBox iOS 是代理 / 组网类应用，重签或配置签名时，**主 App 和 `NetBoxTunnel` 扩展都必须具备以下权限**，否则无法启动本地 VPN 隧道（可能表现为「无法访问 App Group 容器」或启动隧道失败）：

- **Network Extension**（`com.apple.developer.networking.networkextension`，值需包含 `packet-tunnel-provider`）
- **App Group**（默认 `group.com.netbox.app`，也可以是自定义 group，但主 App 与扩展必须使用同一个）

购买签名证书或描述文件前请确认：

- 很多便宜的「基础版 P12」只开通了普通 App 权限，**不包含 Network Extension**，签完也开不了 VPN 隧道。购买前一定要确认包含 **Network Extension（packet-tunnel-provider）** 与 **App Group**，或使用**个人开发者定制证书**（付费 Apple Developer 账号）。
- **7 天免费签名（免费 Apple ID）无法使用**：免费签名不提供 Network Extension 与 App Group 能力，无法创建本地 TUN 隧道。

## 能力说明

| 能力 | Android | iOS |
| --- | --- | --- |
| Mihomo 本地内核 | 支持 | 支持（Network Extension + gomobile） |
| EasyTier 本地内核 | 支持 | 支持（官方 easytier-ios，无 TUN + SOCKS5 并入 Mihomo） |
| EasyTier 独立组网（仅代理 EasyTier 网段） | 支持（VpnService + hev） | 支持（Mihomo TUN 仅接管 EasyTier 网段） |
| EasyTier 被动模式 / config-server | 支持 | 暂不支持 |
| EasyTier 开机自启 | 支持 | 不支持（配置页已隐藏该开关） |
| 本地隧道 | VpnService | NEPacketTunnelProvider（gVisor） |
| 按应用分流 | 支持 | 不支持 |
| 远端 Mihomo 控制器 | 预留 | 支持（可切换） |
| 配置 / 订阅 / 备份 / 日志 | 支持 | 支持 |
| AI 配置助手 | 支持 | 支持 |
| Root / 热点共享 | 不支持 | 不支持 |

### iOS 已知限制

- **EasyTier 被动模式（config-server）暂不支持**：iOS 只支持手动 TOML 网络配置，配置页隐藏了「被动模式（远程管理）」与远程管理地址输入；若备份或旧设置中带有 `passiveMode = true`，启动时会明确提示「iOS 暂不支持 EasyTier 被动模式（config-server）」。
- **开机自启 EasyTier 不支持**：iOS 配置页已隐藏该开关，EasyTier 只随本地隧道在前台启动。
- **EasyTier 仅在本地隧道模式下可用**：切换到远端控制器模式后，EasyTier 显示不可用。
- **远端动态路由需手动同步**：对端新发布的网段不会自动刷新，需要在 EasyTier 面板点击「同步路由」。
- **不支持按应用分流**：iOS 没有与 Android `VpnService` 等价的按包名白/黑名单机制。
- **内存限制**：Mihomo 与 EasyTier 同处一个 Network Extension 进程，iOS 对扩展有约 50 MB 级的内存上限；若被系统因内存压力回收，可减少同时运行的 EasyTier 网络后重试。

## 打包前检查

```bash
# 确认 APK 中没有 Root / 热点残留
unzip -l composeApp/build/outputs/apk/release/composeApp-release.apk | grep lib/arm64-v8a

# 全项目搜索（应只剩历史注释或说明文档中的“已移除”描述）
grep -R "RootBackend\|RootShell\|HotspotTileService\|TunHotspot\|vpnhotspotd\|libsu" composeApp/src iosApp scripts || true
```

## 来源与致谢

- 本项目基于 **[Atomseek/NetBox](https://github.com/Atomseek/NetBox)** 修改而来。原项目提供了 Android 端的整体设计、Compose 界面、配置 / 订阅 / 备份 / AI 助手与本地隧道实现，应用图标也沿用了原项目的自适应图标设计；本仓库在其基础上重构为 Kotlin Multiplatform 跨平台工程（Android + iOS），并按需求移除了 Root 与热点共享功能。感谢 Atomseek 及所有贡献者的开源工作。
- 同时感谢以下上游开源项目：
  - [MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo) — 代理内核
  - [EasyTier/EasyTier](https://github.com/EasyTier/EasyTier) — 组网内核（含官方 `easytier-ios`）
  - [heiher/hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) — Android 免 Root TUN 隧道
  - [Zephyruso/zashboard](https://github.com/Zephyruso/zashboard) — 离线 Web 面板
  - Kotlin Multiplatform、Compose Multiplatform、miuix、Ktor、Okio 等基础设施项目
