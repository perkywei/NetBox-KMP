import Foundation
import Security

enum AppConstants {
    /// Fallback App Group identifier; the real one is resolved from the signed
    /// entitlements / embedded provisioning profile at runtime so that re-signed
    /// builds with a different App Group still work.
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

/// App Groups declared in the code signature of the running process (empty if stripped).
func signedAppGroups() -> [String] {
    var result: [String] = []
    if let task = SecTaskCreateFromSelf(nil),
       let value = SecTaskCopyValueForEntitlement(task, "com.apple.security.application-groups" as CFString, nil),
       let array = value as? NSArray {
        result.append(contentsOf: array.compactMap { $0 as? String })
    }
    return result
}

/// App Groups listed in the embedded provisioning profile (used when the entitlement
/// was stripped but the profile still permits a group, or to discover a custom group id).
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

/// App Group identifiers to try, most specific first, ending with the built-in default.
func candidateAppGroupIdentifiers() -> [String] {
    var items: [String] = []
    items.append(contentsOf: signedAppGroups())
    items.append(contentsOf: profileAppGroups())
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
    let signed = signedAppGroups()
    let profile = profileAppGroups()
    if signed.isEmpty {
        if !profile.isEmpty {
            return "当前签名缺少 App Group 权限（entitlements 中没有 application-groups），描述文件允许的 App Group 为 \(profile.joined(separator: ", "))。请重签时保留 application-groups 权限"
        }
        return "当前签名没有 App Group 权限（entitlements 中没有 application-groups），描述文件也不包含 App Group。请使用开启了 App Groups 能力的开发者证书重新签名主 App 和 NetBoxTunnel 扩展"
    }
    if profile.isEmpty {
        return "签名中声明了 App Group（\(signed.joined(separator: ", "))），但包内未找到描述文件或描述文件没有 App Group，请用包含该 App Group 的描述文件重签"
    }
    return "签名声明的 App Group 为 \(signed.joined(separator: ", "))，描述文件允许的 App Group 为 \(profile.joined(separator: ", "))，无法打开共享容器；请确认该 App Group 已在开发者账号注册并同时配置到主 App 与扩展的 App ID"
}
