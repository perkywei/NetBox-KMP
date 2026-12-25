# NetBox KMP 实施状态

## 已完成

### 工程骨架

- [x] 新建 `NetBox-KMP`，保留原 `NetBox-main` 不修改。
- [x] 配置 Android target、iosArm64、iosSimulatorArm64。
- [x] 引入 Compose Multiplatform、miuix、Haze、Ktor、Okio、kotlinx.serialization。

### 共享层迁移

- [x] 迁移共享数据模型，删除 Root / Hotspot 模型。
- [x] 建立 `PlatformBridge` 与 `NetBoxBackend` expect/actual 抽象。
- [x] 建立 AppFile、JSON、时间、NetworkPrefs、CommonStore 兼容层。
- [x] 迁移 AI 配置助手并移除 Context / Root / Hotspot 依赖。
- [x] 迁移配置、总览、面板、日志、编辑器、应用分流、设置与 AI 页面。

### Android

- [x] 配置 Manifest、FileProvider、签名、arm64 ABI。
- [x] 迁移 VpnService、EasyTier 进程管理、开机接收器与 QS 磁贴。
- [x] 移除 libsu、Root 模块、TunHotspot 与热点磁贴。
- [x] 编写资源准备脚本并暂存 Mihomo / EasyTier / yq / GEO / Zashboard / hev AAR。
- [x] `compileDebugKotlinAndroid` 通过。
- [x] `assembleRelease` 通过。
- [x] APK 中确认包含 libmihomo、libeasytier、libhev-socks5-tunnel、GEO 与 dashboard.zip。
- [x] APK 扫描未发现 RootBackend / RootShell / HotspotTileService / TunHotspot / vpnhotspotd / libsu。

### iOS

- [x] 创建 SwiftUI 壳工程与 Kotlin framework 构建脚本。
- [x] 实现 IosHostApi、文件选择、分享、剪贴板、时区与 WKWebView 桥接。
- [x] 实现远程 Mihomo 控制器后端。
- [x] 配置 Info.plist、AppIcon、ATS 本地网络访问说明。
- [x] 新增 `NetBoxTunnel` Network Extension target（`NEPacketTunnelProvider`）。
- [x] 新增 `iosApp/Go/mihomo-bridge` gomobile 桥接（mihomo v1.19.36 + gVisor TUN + file-descriptor）。
- [x] 新增 App Group 共享配置 / GEO / dashboard / 日志，以及 App 与扩展 entitlements。
- [x] `IosBackend` 支持 iOS 本地隧道与远程控制器切换；设置页增加模式开关。
- [x] 本地验证 Go 桥接可编译；iOS Kotlin 目标编译通过。
- [ ] 在 macOS 上运行 `scripts/ios/build-mihomo-core.sh` 生成 `MihomoCore.xcframework`。
- [ ] 在 macOS + Xcode 上编译 Swift 扩展、Archive 与真机验证。
- [ ] 真机验证本地 TUN 启动、DNS、流量转发、配置重载、日志与面板。

## 待办

### Android 运行验证

- [ ] 真机验证首次 VPN 授权、Mihomo 启动、订阅导入与面板加载。
- [ ] 真机验证 EasyTier 本地实例、开机自启和 QS 磁贴。
- [ ] 验证备份导出/恢复与 AI 助手网络请求。

### iOS

- [ ] macOS 上执行 `scripts/ios/build-mihomo-core.sh` 与 `embedAndSignAppleFrameworkForXcode`。
- [ ] 配置签名 Team、Bundle ID / App Group 并 Archive。
- [ ] 真机验证本地隧道、远端控制器、本地网络权限与文件导入导出。

### 后续增强

- [x] iOS EasyTier 本地运行（官方 easytier-ios 静态库，no_tun + SOCKS5 并入 Mihomo 规则）。
- [ ] iOS EasyTier 真机验证与被动模式（config-server）支持。
- [ ] 为 commonMain 的 Ktor 请求补齐真正的代理配置（当前 `useProxy` 主要影响 Android 本地后端）。
- [ ] 根据真机反馈调整 iOS 安全区域与键盘避让。
