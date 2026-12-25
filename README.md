# NetBox KMP

基于 Kotlin Multiplatform + Compose Multiplatform 的 NetBox 跨平台工程。

- Android：免 Root 的 `VpnService` + `hev-socks5-tunnel` 本地隧道，内置 Mihomo / EasyTier 内核。
- iOS：`NEPacketTunnelProvider` Network Extension 内嵌 Mihomo（gomobile `MihomoCore.xcframework` + gVisor TUN），支持本地 TUN；同时保留远端控制器模式。EasyTier 在 iOS 暂未实现。
- 已移除：Root 功能、Root 模块、热点共享、TunHotspot、libsu、vpnhotspotd。

> iOS 端需要 App Group（默认 `group.com.netbox.app`）在主 App 与 `NetBoxTunnel` 扩展之间共享配置、GEO 与日志。首次使用前需在 macOS 上构建 `MihomoCore.xcframework`。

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

需要 macOS + Xcode 16+、JDK 17、Go 1.25+。

1. 构建 Mihomo Go 内核框架（首次或升级 mihomo 后执行一次）：

```bash
chmod +x scripts/ios/build-mihomo-core.sh
./scripts/ios/build-mihomo-core.sh
```

脚本会在 `iosApp/Framework/MihomoCore.xcframework` 生成 gomobile 静态框架，并下载 Go 模块依赖。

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

1. 安装 Go / Java 17，构建 `MihomoCore.xcframework`
2. 调用 Gradle 构建 KMP framework 并执行 `xcodebuild archive`
3. 将归档打包为未签名 IPA 并上传为 Actions artifact

触发方式：

- 在 GitHub 仓库的 **Actions → Build iOS IPA → Run workflow** 手动运行
- 或本地执行 `gh workflow run ios.yml --ref main`

构建完成后在对应 run 页面下载 `NetBox-unsigned-ipa` artifact。该 IPA **未签名**，需要自行使用 Apple 开发者证书、描述文件（含 `NEPacketTunnelProvider` 与 App Group 权限）重签后才能安装到真机。

## 能力说明

| 能力 | Android | iOS |
| --- | --- | --- |
| Mihomo 本地内核 | 支持 | 支持（Network Extension + gomobile） |
| EasyTier 本地内核 | 支持 | 暂不支持 |
| 本地隧道 | VpnService | NEPacketTunnelProvider（gVisor） |
| 远端 Mihomo 控制器 | 预留 | 支持（可切换） |
| 配置 / 订阅 / 备份 / 日志 | 支持 | 支持 |
| AI 配置助手 | 支持 | 支持 |
| Root / 热点共享 | 不支持 | 不支持 |

## 打包前检查

```bash
# 确认 APK 中没有 Root / 热点残留
unzip -l composeApp/build/outputs/apk/release/composeApp-release.apk | grep lib/arm64-v8a

# 全项目搜索（应只剩历史注释或说明文档中的“已移除”描述）
grep -R "RootBackend\|RootShell\|HotspotTileService\|TunHotspot\|vpnhotspotd\|libsu" composeApp/src iosApp scripts || true
```
