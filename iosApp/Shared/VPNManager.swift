import Foundation
import Combine
import NetworkExtension

/// App-side manager for the NetBox Mihomo PacketTunnel extension.
final class VPNManager: ObservableObject {
    static let shared = VPNManager()

    @Published private(set) var status: NEVPNStatus = .disconnected
    @Published var errorMessage: String?

    private var manager: NETunnelProviderManager?
    private var statusObserver: NSObjectProtocol?
    private var didLoad = false

    private init() {}

    deinit {
        if let observer = statusObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    var isConnected: Bool { (manager?.connection.status ?? status) == .connected }

    /// Re-signing tools may rewrite the app's bundle identifiers (e.g. appending a team suffix).
    /// Resolve the embedded extension's actual bundle id instead of hardcoding it.
    private var resolvedTunnelBundleIdentifier: String {
        if let pluginsURL = Bundle.main.builtInPlugInsURL,
           let items = try? FileManager.default.contentsOfDirectory(
               at: pluginsURL,
               includingPropertiesForKeys: nil
           ) {
            for url in items where url.pathExtension == "appex" {
                if let bundle = Bundle(url: url), let identifier = bundle.bundleIdentifier {
                    return identifier
                }
            }
        }
        return AppConstants.tunnelBundleIdentifier
    }

    // MARK: - Manager loading

    func loadManager(completion: (() -> Void)? = nil) {
        NETunnelProviderManager.loadAllFromPreferences { [weak self] managers, error in
            guard let self = self else {
                completion?()
                return
            }
            if let error = error {
                self.errorMessage = "加载 VPN 配置失败: \(error.localizedDescription)"
                completion?()
                return
            }
            self.manager = self.selectManager(from: managers)
            self.didLoad = true
            self.observeStatus()
            completion?()
        }
    }

    private func selectManager(from managers: [NETunnelProviderManager]?) -> NETunnelProviderManager {
        let expectedId = resolvedTunnelBundleIdentifier
        if let existing = managers?.first(where: {
            ($0.protocolConfiguration as? NETunnelProviderProtocol)?.providerBundleIdentifier
                == expectedId
        }) {
            return existing
        }
        if let first = managers?.first {
            return first
        }
        return createManager()
    }

    private func createManager() -> NETunnelProviderManager {
        let manager = NETunnelProviderManager()
        let proto = NETunnelProviderProtocol()
        proto.providerBundleIdentifier = resolvedTunnelBundleIdentifier
        proto.serverAddress = "NetBox"
        proto.disconnectOnSleep = false
        manager.protocolConfiguration = proto
        manager.localizedDescription = "NetBox"
        manager.isEnabled = true
        return manager
    }

    private func loadManagerSync() -> NETunnelProviderManager? {
        if didLoad, let existing = manager {
            return existing
        }
        let semaphore = DispatchSemaphore(value: 0)
        var loadedManager: NETunnelProviderManager?
        NETunnelProviderManager.loadAllFromPreferences { [weak self] managers, error in
            guard let self = self else {
                semaphore.signal()
                return
            }
            if error == nil {
                loadedManager = self.selectManager(from: managers)
            }
            semaphore.signal()
        }
        _ = semaphore.wait(timeout: .now() + 10)
        if let loadedManager = loadedManager {
            manager = loadedManager
            didLoad = true
            observeStatus()
            return loadedManager
        }
        return nil
    }

    private func observeStatus() {
        if let observer = statusObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        guard let connection = manager?.connection else { return }
        statusObserver = NotificationCenter.default.addObserver(
            forName: .NEVPNStatusDidChange,
            object: connection,
            queue: .main
        ) { [weak self] _ in
            self?.status = connection.status
        }
        let current = connection.status
        if Thread.isMainThread {
            status = current
        } else {
            DispatchQueue.main.async { [weak self] in self?.status = current }
        }
    }

    // MARK: - Start / stop / reload

    /// Writes config.yaml into the shared container, copies bundled resources, then starts the tunnel.
    /// Returns an empty string on success or a human-readable error message.
    func start(configYaml: String) -> String {
        guard let container = appGroupContainerURL() else {
            return "无法访问 App Group 容器：\(appGroupDiagnostic())"
        }
        let homeDir = container.appendingPathComponent("mihomo", isDirectory: true)
        do {
            try FileManager.default.createDirectory(at: homeDir, withIntermediateDirectories: true)
            try configYaml.write(
                to: homeDir.appendingPathComponent("config.yaml"),
                atomically: true,
                encoding: .utf8
            )
            try prepareSharedResources(container: container)
        } catch {
            return "准备运行配置失败: \(error.localizedDescription)"
        }

        guard let manager = loadManagerSync() else {
            return "加载 VPN 配置失败，请重试"
        }
        if manager.connection.status == .connected || manager.connection.status == .connecting {
            return ""
        }
        manager.isEnabled = true

        if let error = savePreferencesSync(manager) {
            return "保存 VPN 配置失败: \(error.localizedDescription)"
        }
        if let error = reloadPreferencesSync(manager) {
            return "重新加载 VPN 配置失败: \(error.localizedDescription)"
        }
        guard let session = manager.connection as? NETunnelProviderSession else {
            return "VPN 会话不可用"
        }
        return startTunnelSync(session)
    }

    func stop() -> String {
        guard let manager = loadManagerSync() else {
            return ""
        }
        manager.connection.stopVPNTunnel()
        return ""
    }

    /// Updates config.yaml and asks the running extension to restart Mihomo with the new config.
    func reload(configYaml: String) -> String {
        guard let container = appGroupContainerURL() else {
            return "无法访问 App Group 容器：\(appGroupDiagnostic())"
        }
        let homeDir = container.appendingPathComponent("mihomo", isDirectory: true)
        do {
            try FileManager.default.createDirectory(at: homeDir, withIntermediateDirectories: true)
            try configYaml.write(
                to: homeDir.appendingPathComponent("config.yaml"),
                atomically: true,
                encoding: .utf8
            )
        } catch {
            return "写入配置失败: \(error.localizedDescription)"
        }

        guard let manager = loadManagerSync() else {
            return "VPN 会话不可用"
        }
        let current = manager.connection.status
        if current != .connected && current != .connecting {
            return ""
        }
        return sendMessageSync(["action": "reload"])
    }

    /// Returns a JSON string: {"status":"connected","connected":true,"raw":3}
    func statusJSON() -> String {
        let current = manager?.connection.status ?? status
        let name: String
        switch current {
        case .connected: name = "connected"
        case .connecting: name = "connecting"
        case .disconnecting: name = "disconnecting"
        case .reasserting: name = "reasserting"
        case .invalid: name = "invalid"
        default: name = "disconnected"
        }
        let payload: [String: Any] = [
            "status": name,
            "connected": current == .connected,
            "raw": current.rawValue,
        ]
        if let data = try? JSONSerialization.data(withJSONObject: payload),
           let json = String(data: data, encoding: .utf8) {
            return json
        }
        return "{\"status\":\"disconnected\",\"connected\":false,\"raw\":0}"
    }

    /// Sends a provider message synchronously and returns the raw response text ("" on failure).
    func providerMessage(_ message: [String: Any]) -> String {
        sendMessageSync(message)
    }

    // MARK: - Provider messages

    private func sendMessageSync(_ message: [String: Any]) -> String {
        guard let manager = loadManagerSync(),
              let session = manager.connection as? NETunnelProviderSession else {
            return "VPN 会话不可用"
        }
        guard let data = try? JSONSerialization.data(withJSONObject: message) else {
            return "消息编码失败"
        }
        let semaphore = DispatchSemaphore(value: 0)
        var responseData: Data?
        do {
            try session.sendProviderMessage(data) { response in
                responseData = response
                semaphore.signal()
            }
        } catch {
            return "发送隧道消息失败: \(error.localizedDescription)"
        }
        if semaphore.wait(timeout: .now() + 15) == .timedOut {
            return "等待隧道响应超时"
        }
        guard let responseData = responseData,
              let response = String(data: responseData, encoding: .utf8),
              !response.isEmpty else {
            return ""
        }
        if response == "ok" { return "" }
        if response.hasPrefix("ERR:") {
            return String(response.dropFirst(4))
        }
        return response
    }

    // MARK: - Async wrappers

    private func savePreferencesSync(_ manager: NETunnelProviderManager) -> Error? {
        let semaphore = DispatchSemaphore(value: 0)
        var result: Error?
        manager.saveToPreferences { error in
            result = error
            semaphore.signal()
        }
        if semaphore.wait(timeout: .now() + 10) == .timedOut {
            return NSError(domain: "NetBoxVPN", code: -1,
                           userInfo: [NSLocalizedDescriptionKey: "保存 VPN 配置超时"])
        }
        return result
    }

    private func reloadPreferencesSync(_ manager: NETunnelProviderManager) -> Error? {
        let semaphore = DispatchSemaphore(value: 0)
        var result: Error?
        manager.loadFromPreferences { error in
            result = error
            semaphore.signal()
        }
        if semaphore.wait(timeout: .now() + 10) == .timedOut {
            return NSError(domain: "NetBoxVPN", code: -2,
                           userInfo: [NSLocalizedDescriptionKey: "读取 VPN 配置超时"])
        }
        return result
    }

    private func startTunnelSync(_ session: NETunnelProviderSession) -> String {
        do {
            try session.startTunnel()
            return ""
        } catch {
            return "启动隧道失败: \(error.localizedDescription)"
        }
    }

    // MARK: - Shared resources

    private func prepareSharedResources(container: URL) throws {
        let fileManager = FileManager.default
        let homeDir = container.appendingPathComponent("mihomo", isDirectory: true)
        try fileManager.createDirectory(at: homeDir, withIntermediateDirectories: true)

        // Copy GEO databases into the shared Mihomo home directory.
        for name in AppConstants.geoFileNames {
            let dest = homeDir.appendingPathComponent(name)
            if fileManager.fileExists(atPath: dest.path) { continue }
            let base = (name as NSString).deletingPathExtension
            let ext = (name as NSString).pathExtension
            guard let src = Bundle.main.url(forResource: base, withExtension: ext) else { continue }
            try? fileManager.copyItem(at: src, to: dest)
        }

        // Copy the offline dashboard directory if it is bundled.
        let dashDest = homeDir.appendingPathComponent("dashboard", isDirectory: true)
        if !fileManager.fileExists(atPath: dashDest.appendingPathComponent("index.html").path),
           let dashSrc = Bundle.main.url(forResource: "dashboard", withExtension: nil) {
            try? fileManager.removeItem(at: dashDest)
            try? fileManager.copyItem(at: dashSrc, to: dashDest)
        }
    }
}
