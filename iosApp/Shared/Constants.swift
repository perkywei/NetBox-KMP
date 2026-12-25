import Foundation

enum AppConstants {
    /// Must match the App Group configured in both targets' entitlements.
    static let appGroupIdentifier = "group.com.netbox.app"
    /// Must match the PacketTunnel extension bundle identifier.
    static let tunnelBundleIdentifier = "com.netbox.app.tunnel"
    static let externalControllerAddr = "127.0.0.1:9090"
    static let tunAddress = "198.18.0.1"
    static let tunSubnetMask = "255.255.0.0"
    static let tunDNS = "198.18.0.2"
    static let defaultMTU = 9000
    static let geoFileNames = ["geoip.metadb", "geosite.dat", "geoip.dat", "country.mmdb"]
}

func appGroupContainerURL() -> URL? {
    FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: AppConstants.appGroupIdentifier)
}
