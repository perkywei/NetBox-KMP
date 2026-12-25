import Foundation
import NetworkExtension
import Darwin
import MihomoCore

final class PacketTunnelProvider: NEPacketTunnelProvider {
    private var proxyStarted = false
    private var tunFd: Int32 = -1
    private var gcTimer: DispatchSourceTimer?
    private var activeMode: String = EasyTierManifest.mihomoMode

    private var containerURL: URL? { appGroupContainerURL() }
    private var homeDirURL: URL? {
        containerURL?.appendingPathComponent("mihomo", isDirectory: true)
    }
    private var logFileURL: URL? {
        containerURL?.appendingPathComponent("netbox/logs/mihomo.log")
    }

    /// Persists the last tunnel/EasyTier startup error so the app can show it instead of
    /// silently falling back to "not connected". Cleared on every successful start.
    private func writeStartError(_ message: String) {
        guard let container = containerURL else { return }
        let dir = container.appendingPathComponent("netbox/run", isDirectory: true)
        let url = dir.appendingPathComponent("easytier_start_error.txt")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        if let data = message.data(using: .utf8) {
            try? data.write(to: url)
        }
    }

    // MARK: - Logging

    private func log(_ message: String) {
        let line = "[\(Date())] [Tunnel] \(message)\n"
        NSLog("[NetBoxTunnel] \(message)")
        guard let logURL = logFileURL else { return }
        try? FileManager.default.createDirectory(
            at: logURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        guard let data = line.data(using: .utf8) else { return }
        if FileManager.default.fileExists(atPath: logURL.path),
           let handle = try? FileHandle(forWritingTo: logURL) {
            handle.seekToEndOfFile()
            handle.write(data)
            try? handle.close()
        } else {
            try? data.write(to: logURL)
        }
    }

    // MARK: - Tunnel lifecycle

    override func startTunnel(options: [String: NSObject]?, completionHandler: @escaping (Error?) -> Void) {
        guard let homeDir = homeDirURL else {
            completionHandler(PacketTunnelError.containerUnavailable)
            return
        }
        do {
            try FileManager.default.createDirectory(at: homeDir, withIntermediateDirectories: true)
        } catch {
            writeStartError("创建共享目录失败: \(error.localizedDescription)")
            completionHandler(error)
            return
        }

        writeStartError("")

        if let logURL = logFileURL {
            try? FileManager.default.createDirectory(
                at: logURL.deletingLastPathComponent(),
                withIntermediateDirectories: true
            )
            var logErr: NSError?
            BridgeSetLogFile(logURL.path, &logErr)
            if let logErr = logErr {
                log("BridgeSetLogFile failed: \(logErr.localizedDescription)")
            }
        }
        BridgeUpdateLogLevel("info")
        BridgeSetHomeDir(homeDir.path)

        let manifest = EasyTierManifest.load(containerURL: containerURL)
        activeMode = manifest?.mode ?? EasyTierManifest.mihomoMode
        log("startTunnel: mode=\(activeMode) easyTierInstances=\(manifest?.instances.count ?? 0) cidrs=\(manifest?.cidrs.count ?? 0)")

        let configPath = homeDir.appendingPathComponent("config.yaml").path
        guard FileManager.default.fileExists(atPath: configPath) else {
            log("config.yaml not found at \(configPath)")
            writeStartError("找不到 config.yaml（请先在 App 中添加 EasyTier 网络或 Mihomo 配置）")
            completionHandler(PacketTunnelError.configNotFound)
            return
        }

        log("startTunnel: setting network settings")
        let settings = createTunnelSettings(mode: activeMode, cidrs: manifest?.cidrs ?? [])
        setTunnelNetworkSettings(settings) { [weak self] error in
            guard let self = self else { return }
            if let error = error {
                self.log("setTunnelNetworkSettings failed: \(error.localizedDescription)")
                self.writeStartError("设置 TUN 失败: \(error.localizedDescription)")
                completionHandler(error)
                return
            }
            guard let fd = self.findTunnelFileDescriptor() else {
                self.log("utun file descriptor not found")
                self.writeStartError("未找到 utun 文件描述符")
                completionHandler(PacketTunnelError.tunnelFDNotFound)
                return
            }
            self.tunFd = fd
            self.log("found utun fd: \(fd)")

            var fdErr: NSError?
            BridgeSetTUNFd(fd, &fdErr)
            if let fdErr = fdErr {
                self.log("BridgeSetTUNFd failed: \(fdErr.localizedDescription)")
                self.writeStartError("设置 TUN fd 失败: \(fdErr.localizedDescription)")
                completionHandler(fdErr)
                return
            }

            // EasyTier must be up before Mihomo starts so the injected SOCKS5 proxy is reachable.
            EasyTierRuntime.shared.configureLogging(containerURL: self.containerURL)
            let etErr = self.applyEasyTier(manifest)
            if !etErr.isEmpty {
                self.log("EasyTier start issues: \(etErr)")
            }
            if self.activeMode == EasyTierManifest.easyTierOnlyMode,
               let manifest = manifest,
               !manifest.instances.isEmpty,
               EasyTierRuntime.shared.runningNames().isEmpty {
                let detail = etErr.isEmpty ? "EasyTier 实例未运行" : etErr
                self.log("EasyTier-only mode failed to start any instance: \(detail)")
                self.writeStartError("EasyTier 启动失败: \(detail)")
                completionHandler(PacketTunnelError.easyTierFailed(etErr))
                return
            }

            var startErr: NSError?
            BridgeStartWithExternalController(AppConstants.externalControllerAddr, "", &startErr)
            if let startErr = startErr {
                self.log("BridgeStartWithExternalController failed: \(startErr.localizedDescription)")
                self.writeStartError("Mihomo 启动失败: \(startErr.localizedDescription)")
                completionHandler(startErr)
                return
            }

            self.writeStartError("")
            self.proxyStarted = true
            self.log("Mihomo started, version=\(BridgeVersion() ?? "unknown")")
            self.startMemoryManagement()
            completionHandler(nil)
        }
    }

    override func stopTunnel(with reason: NEProviderStopReason, completionHandler: @escaping () -> Void) {
        log("stopTunnel reason=\(reason.rawValue)")
        stopMemoryManagement()
        if proxyStarted {
            BridgeStopProxy()
            proxyStarted = false
        }
        EasyTierRuntime.shared.stopAll()
        completionHandler()
    }

    override func handleAppMessage(_ messageData: Data, completionHandler: ((Data?) -> Void)?) {
        guard let object = try? JSONSerialization.jsonObject(with: messageData),
              let message = object as? [String: Any],
              let action = message["action"] as? String else {
            completionHandler?("ERR:invalid message".data(using: .utf8))
            return
        }

        switch action {
        case "reload":
            let result = reloadEngine()
            completionHandler?((result.isEmpty ? "ok" : "ERR:\(result)").data(using: .utf8))

        case "get_status":
            let payload: [String: Any] = [
                "running": proxyStarted && BridgeIsRunning(),
                "version": BridgeVersion() ?? "",
                "upload": BridgeGetUploadTraffic(),
                "download": BridgeGetDownloadTraffic(),
            ]
            completionHandler?(jsonData(payload))

        case "get_traffic":
            let payload: [String: Any] = [
                "upload": BridgeGetUploadTraffic(),
                "download": BridgeGetDownloadTraffic(),
            ]
            completionHandler?(jsonData(payload))

        case "get_version":
            completionHandler?(jsonData(["version": BridgeVersion() ?? "unknown"]))

        case "easytier.status":
            let manifest = EasyTierManifest.load(containerURL: containerURL)
            let json = EasyTierRuntime.shared.statusJSON(mode: activeMode, manifest: manifest)
            completionHandler?(json.data(using: .utf8))

        case "easytier.peers":
            completionHandler?(EasyTierRuntime.shared.peersJSON().data(using: .utf8))

        case "easytier.routes":
            completionHandler?(EasyTierRuntime.shared.routesJSON().data(using: .utf8))

        case "easytier.cidrs":
            completionHandler?(EasyTierRuntime.shared.cidrsJSON().data(using: .utf8))

        default:
            completionHandler?("ERR:unknown action".data(using: .utf8))
        }
    }

    // MARK: - EasyTier

    /// Reconciles EasyTier instances with the manifest and hands the loopback SOCKS5
    /// endpoint plus CIDR rules to the Mihomo Go bridge.
    private func applyEasyTier(_ manifest: EasyTierManifest?) -> String {
        let runtime = EasyTierRuntime.shared
        guard let manifest = manifest, !manifest.instances.isEmpty else {
            _ = runtime.reconcile(manifest: nil)
            BridgeSetEasyTierProxy(0, "", false, "")
            return ""
        }
        let err = runtime.reconcile(manifest: manifest)
        if !err.isEmpty {
            log("EasyTier reconcile error: \(err)")
        }
        let names = runtime.runningNames()
        let port: Int32 = names.isEmpty ? 0 : manifest.primarySocksPort
        BridgeSetEasyTierProxy(port, manifest.cidrs.joined(separator: ","), manifest.magicDnsLink, manifest.magicDnsSuffix)
        log("EasyTier applied: port=\(port) cidrs=\(manifest.cidrs.count) magicDns=\(manifest.magicDnsLink) running=\(names.count)")
        return err
    }

    // MARK: - Engine reload

    private func reloadEngine() -> String {
        guard let homeDir = homeDirURL else {
            return "shared container unavailable"
        }
        let configPath = homeDir.appendingPathComponent("config.yaml").path
        guard FileManager.default.fileExists(atPath: configPath) else {
            return "config.yaml not found"
        }

        let manifest = EasyTierManifest.load(containerURL: containerURL)
        let newMode = manifest?.mode ?? EasyTierManifest.mihomoMode
        if newMode != activeMode {
            return "EasyTier 模式已变化，需要重启隧道"
        }
        let etErr = applyEasyTier(manifest)
        if newMode == EasyTierManifest.easyTierOnlyMode,
           let manifest = manifest,
           !manifest.instances.isEmpty,
           EasyTierRuntime.shared.runningNames().isEmpty {
            return "EasyTier 启动失败: \(etErr)"
        }

        if proxyStarted {
            BridgeStopProxy()
            proxyStarted = false
            tunFd = -1
        }
        if tunFd <= 0, let fd = findTunnelFileDescriptor() {
            tunFd = fd
        }
        guard tunFd > 0 else {
            return "utun file descriptor unavailable"
        }
        var fdErr: NSError?
        BridgeSetTUNFd(tunFd, &fdErr)
        if let fdErr = fdErr {
            return fdErr.localizedDescription
        }
        var startErr: NSError?
        BridgeStartWithExternalController(AppConstants.externalControllerAddr, "", &startErr)
        if let startErr = startErr {
            return startErr.localizedDescription
        }
        proxyStarted = true
        log("Mihomo reloaded (mode=\(activeMode))")
        return ""
    }

    // MARK: - TUN configuration

    private func createTunnelSettings(mode: String, cidrs: [String]) -> NEPacketTunnelNetworkSettings {
        let settings = NEPacketTunnelNetworkSettings(tunnelRemoteAddress: "254.1.1.1")

        let ipv4 = NEIPv4Settings(
            addresses: [AppConstants.tunAddress],
            subnetMasks: [AppConstants.tunSubnetMask]
        )
        if mode == EasyTierManifest.easyTierOnlyMode {
            // Only take over EasyTier subnets; normal internet traffic stays outside the tunnel.
            var routes: [NEIPv4Route] = []
            for cidr in cidrs {
                if let (network, mask) = ipv4NetworkAndMask(from: cidr) {
                    routes.append(NEIPv4Route(destinationAddress: network, subnetMask: mask))
                }
            }
            if routes.isEmpty {
                // Keep the tunnel alive until EasyTier advertises routes.
                routes.append(NEIPv4Route(destinationAddress: "172.19.0.0", subnetMask: "255.255.255.252"))
            }
            ipv4.includedRoutes = routes
            settings.ipv4Settings = ipv4
            settings.mtu = NSNumber(value: AppConstants.defaultMTU)
            return settings
        }

        ipv4.includedRoutes = [NEIPv4Route.default()]
        settings.ipv4Settings = ipv4

        let dns = NEDNSSettings(servers: [AppConstants.tunDNS])
        dns.matchDomains = [""]
        settings.dnsSettings = dns

        settings.mtu = NSNumber(value: AppConstants.defaultMTU)
        return settings
    }

    private func ipv4NetworkAndMask(from cidr: String) -> (String, String)? {
        let parts = cidr.trimmingCharacters(in: .whitespaces).split(separator: "/")
        guard let ipPart = parts.first else { return nil }
        let prefix = parts.count > 1 ? (Int(parts[1]) ?? 32) : 32
        guard (0...32).contains(prefix) else { return nil }
        let octets = ipPart.split(separator: ".").compactMap { UInt32($0) }
        guard octets.count == 4, octets.allSatisfy({ $0 <= 255 }) else { return nil }
        let ipInt = (octets[0] << 24) | (octets[1] << 16) | (octets[2] << 8) | octets[3]
        let maskInt: UInt32 = prefix == 0 ? 0 : (~UInt32(0)) << UInt32(32 - prefix)
        let net = ipInt & maskInt
        let network = "\((net >> 24) & 0xff).\((net >> 16) & 0xff).\((net >> 8) & 0xff).\(net & 0xff)"
        let mask = "\((maskInt >> 24) & 0xff).\((maskInt >> 16) & 0xff).\((maskInt >> 8) & 0xff).\(maskInt & 0xff)"
        return (network, mask)
    }

    /// Find the utun fd created by NEPacketTunnelProvider.
    /// SYSPROTO_CONTROL = 2, UTUN_OPT_IFNAME = 2.
    private func findTunnelFileDescriptor() -> Int32? {
        var buf = [CChar](repeating: 0, count: Int(IFNAMSIZ))
        for fd: Int32 in 0...1024 {
            var len = socklen_t(buf.count)
            if getsockopt(fd, 2, 2, &buf, &len) == 0,
               String(cString: buf).hasPrefix("utun") {
                return fd
            }
        }
        return nil
    }

    // MARK: - Memory management

    private func startMemoryManagement() {
        let timer = DispatchSource.makeTimerSource(queue: .global(qos: .utility))
        timer.schedule(deadline: .now() + 15, repeating: 15)
        timer.setEventHandler {
            BridgeForceGC()
        }
        timer.resume()
        gcTimer = timer
    }

    private func stopMemoryManagement() {
        gcTimer?.cancel()
        gcTimer = nil
    }

    private func jsonData(_ dict: [String: Any]) -> Data? {
        try? JSONSerialization.data(withJSONObject: dict)
    }
}

enum PacketTunnelError: LocalizedError {
    case containerUnavailable
    case configNotFound
    case tunnelFDNotFound
    case easyTierFailed(String)

    var errorDescription: String? {
        switch self {
        case .containerUnavailable:
            return "App Group shared container is unavailable"
        case .configNotFound:
            return "config.yaml not found in shared container"
        case .tunnelFDNotFound:
            return "Could not find utun file descriptor"
        case .easyTierFailed(let detail):
            return "EasyTier failed to start: \(detail)"
        }
    }
}
