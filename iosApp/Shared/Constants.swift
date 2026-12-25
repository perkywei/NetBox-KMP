import Foundation

enum AppConstants {
    /// Default App Group identifier; the actual one is resolved from the embedded
    /// provisioning profile at runtime so re-signed builds with a custom App Group work.
    static let appGroupIdentifier = "group.com.netbox.app"
    /// Fallback for the PacketTunnel extension bundle identifier.
    static let tunnelBundleIdentifier = "com.netbox.app.tunnel"
    static let externalControllerAddr = "127.0.0.1:9090"
    static let tunAddress = "198.18.0.1"
    static let tunSubnetMask = "255.255.0.0"
    static let tunDNS = "198.18.0.2"
    static let defaultMTU = 9000
    static let geoFileNames = ["geoip.metadb", "geosite.dat", "geoip.dat", "country.mmdb"]
}

/// App Groups listed in the embedded provisioning profile.
func profileAppGroups() -> [String] {
    guard let url = Bundle.main.url(forResource: "embedded", withExtension: "mobileprovision"),
          let data = try? Data(contentsOf: url),
          let start = data.range(of: Data("<?xml".utf8))?.lowerBound,
          let end = data.range(of: Data("</plist>".utf8), options: [], in: start..<data.endIndex)?.upperBound
    else { return [] }
    let plistData = data.subdata(in: start..<end)
    guard let object = try? PropertyListSerialization.propertyList(from: plistData, options: [], format: nil),
          let plist = object as? [String: Any],
          let entitlements = plist["Entitlements"] as? [String: Any],
          let groups = entitlements["com.apple.security.application-groups"] as? [Any]
    else { return [] }
    return groups.compactMap { $0 as? String }
}

/// App Group identifiers to try, profile-declared first, ending with the built-in default.
func candidateAppGroupIdentifiers() -> [String] {
    var items = profileAppGroups()
    items.append(AppConstants.appGroupIdentifier)
    var seen = Set<String>()
    return items.filter { !$0.isEmpty && seen.insert($0).inserted }
}

func appGroupContainerURL() -> URL? {
    for identifier in candidateAppGroupIdentifiers() {
        if let url = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: identifier) {
            return url
        }
    }
    return nil
}

/// Human-readable hint for diagnosing App Group failures after re-signing.
func appGroupDiagnostic() -> String {
    let profile = profileAppGroups()
    if profile.isEmpty {
        return "当前安装包缺少描述文件，或描述文件未授权任何 App Group。本地隧道需要开启 App Groups（\(AppConstants.appGroupIdentifier)）和 Network Extensions 能力的开发者证书，并同时重签主 App 与 NetBoxTunnel 扩展"
    }
    return "描述文件允许的 App Group 为 \(profile.joined(separator: ", "))，但无法打开共享容器：请确认重签时保留了 application-groups 权限，且该 App Group 已在开发者账号注册并同时启用在这两个 App ID 上"
}
