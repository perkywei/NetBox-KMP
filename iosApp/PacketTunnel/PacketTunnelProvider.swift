import Foundation
import NetworkExtension
import Darwin
import MihomoCore

final class PacketTunnelProvider: NEPacketTunnelProvider {
    private var proxyStarted = false
    private var tunFd: Int32 = -1
    private var gcTimer: DispatchSourceTimer?

    private var containerURL: URL? { appGroupContainerURL() }
    private var homeDirURL: URL? {
        containerURL?.appendingPathComponent("mihomo", isDirectory: true)
    }
    private var logFileURL: URL? {
        containerURL?.appendingPathComponent("netbox/logs/mihomo.log")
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
            completionHandler(error)
            return
        }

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

        let configPath = homeDir.appendingPathComponent("config.yaml").path
        guard FileManager.default.fileExists(atPath: configPath) else {
            log("config.yaml not found at \(configPath)")
            completionHandler(PacketTunnelError.configNotFound)
            return
        }

        log("startTunnel: setting network settings")
        setTunnelNetworkSettings(createTunnelSettings()) { [weak self] error in
            guard let self = self else { return }
            if let error = error {
                self.log("setTunnelNetworkSettings failed: \(error.localizedDescription)")
                completionHandler(error)
                return
            }
            guard let fd = self.findTunnelFileDescriptor() else {
                self.log("utun file descriptor not found")
                completionHandler(PacketTunnelError.tunnelFDNotFound)
                return
            }
            self.tunFd = fd
            self.log("found utun fd: \(fd)")

            var fdErr: NSError?
            BridgeSetTUNFd(fd, &fdErr)
            if let fdErr = fdErr {
                self.log("BridgeSetTUNFd failed: \(fdErr.localizedDescription)")
                completionHandler(fdErr)
                return
            }

            var startErr: NSError?
            BridgeStartWithExternalController(AppConstants.externalControllerAddr, "", &startErr)
            if let startErr = startErr {
                self.log("BridgeStartWithExternalController failed: \(startErr.localizedDescription)")
                completionHandler(startErr)
                return
            }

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

        default:
            completionHandler?("ERR:unknown action".data(using: .utf8))
        }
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
        log("Mihomo reloaded")
        return ""
    }

    // MARK: - TUN configuration

    private func createTunnelSettings() -> NEPacketTunnelNetworkSettings {
        let settings = NEPacketTunnelNetworkSettings(tunnelRemoteAddress: "254.1.1.1")

        let ipv4 = NEIPv4Settings(
            addresses: [AppConstants.tunAddress],
            subnetMasks: [AppConstants.tunSubnetMask]
        )
        ipv4.includedRoutes = [NEIPv4Route.default()]
        settings.ipv4Settings = ipv4

        let dns = NEDNSSettings(servers: [AppConstants.tunDNS])
        dns.matchDomains = [""]
        settings.dnsSettings = dns

        settings.mtu = NSNumber(value: AppConstants.defaultMTU)
        return settings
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

    var errorDescription: String? {
        switch self {
        case .containerUnavailable:
            return "App Group shared container is unavailable"
        case .configNotFound:
            return "config.yaml not found in shared container"
        case .tunnelFDNotFound:
            return "Could not find utun file descriptor"
        }
    }
}
