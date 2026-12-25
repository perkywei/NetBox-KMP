import SwiftUI
import UIKit
import ComposeApp

final class IosPlatformBridgeImpl: NSObject, IosHostApi {
    // UIDocumentPickerViewController.delegate is weak; keep the delegate objects alive.
    private var filePickerDelegate: FilePickerDelegate?
    private var backupPickerDelegate: BackupPickerDelegate?
    private var directoryPickerDelegate: DirectoryPickerDelegate?

    func appVersion() -> String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "2.0.0"
    }

    func currentTimeMillis() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000.0)
    }

    func openUrl(url: String) {
        guard let encoded = url.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let nsUrl = URL(string: encoded) else { return }
        DispatchQueue.main.async {
            UIApplication.shared.open(nsUrl, options: [:], completionHandler: nil)
        }
    }

    func doCopyToClipboard(text: String) {
        UIPasteboard.general.string = text
    }

    func shareText(text: String) {
        DispatchQueue.main.async {
            let vc = UIActivityViewController(activityItems: [text], applicationActivities: nil)
            Self.topViewController()?.present(vc, animated: true)
        }
    }

    func shareFile(path: String, mime: String) {
        DispatchQueue.main.async {
            let url = URL(fileURLWithPath: path)
            let vc = UIActivityViewController(activityItems: [url], applicationActivities: nil)
            Self.topViewController()?.present(vc, animated: true)
        }
    }

    func pickTextFile(onPicked: @escaping (String, String) -> Void) {
        DispatchQueue.main.async { [weak self] in
            let delegate = FilePickerDelegate(onPicked: onPicked)
            self?.filePickerDelegate = delegate
            let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.text, .plainText, .json], asCopy: true)
            picker.allowsMultipleSelection = false
            picker.delegate = delegate
            Self.topViewController()?.present(picker, animated: true)
        }
    }

    func pickBackupFiles(onPicked: @escaping ([PickedFile]) -> Void) {
        DispatchQueue.main.async { [weak self] in
            let delegate = BackupPickerDelegate(onPicked: onPicked)
            self?.backupPickerDelegate = delegate
            let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.json, .data], asCopy: true)
            picker.allowsMultipleSelection = false
            picker.delegate = delegate
            Self.topViewController()?.present(picker, animated: true)
        }
    }

    func pickBackupDirectory(onPicked: @escaping (String) -> Void) {
        DispatchQueue.main.async { [weak self] in
            let delegate = DirectoryPickerDelegate(onPicked: onPicked)
            self?.directoryPickerDelegate = delegate
            let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.folder], asCopy: false)
            picker.allowsMultipleSelection = false
            picker.delegate = delegate
            Self.topViewController()?.present(picker, animated: true)
        }
    }

    // MARK: - Local Mihomo tunnel (Network Extension)

    func appGroupContainerPath() -> String? {
        appGroupContainerURL()?.path
    }

    func startTunnel(configYaml: String) -> String {
        VPNManager.shared.start(configYaml: configYaml)
    }

    func stopTunnel() -> String {
        VPNManager.shared.stop()
    }

    func reloadTunnel(configYaml: String) -> String {
        VPNManager.shared.reload(configYaml: configYaml)
    }

    func tunnelStatus() -> String {
        VPNManager.shared.statusJSON()
    }

    func easyTierStatus() -> String {
        VPNManager.shared.providerMessage(["action": "easytier.status"])
    }

    func easyTierPeers() -> String {
        VPNManager.shared.providerMessage(["action": "easytier.peers"])
    }

    func easyTierRoutes() -> String {
        VPNManager.shared.providerMessage(["action": "easytier.routes"])
    }

    func easyTierCidrs() -> String {
        VPNManager.shared.providerMessage(["action": "easytier.cidrs"])
    }

    private static func topViewController(_ base: UIViewController? = nil) -> UIViewController? {
        let root = base ?? UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap { $0.windows }
            .first { $0.isKeyWindow }?.rootViewController
        if let nav = root as? UINavigationController { return topViewController(nav.visibleViewController) }
        if let tab = root as? UITabBarController { return topViewController(tab.selectedViewController) }
        if let presented = root?.presentedViewController { return topViewController(presented) }
        return root
    }
}

private final class FilePickerDelegate: NSObject, UIDocumentPickerDelegate {
    let onPicked: (String, String) -> Void
    init(onPicked: @escaping (String, String) -> Void) { self.onPicked = onPicked }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard let url = urls.first else { return }
        let text = (try? String(contentsOf: url, encoding: .utf8)) ?? ""
        onPicked(url.lastPathComponent, text)
    }
}

private final class BackupPickerDelegate: NSObject, UIDocumentPickerDelegate {
    let onPicked: ([PickedFile]) -> Void
    init(onPicked: @escaping ([PickedFile]) -> Void) { self.onPicked = onPicked }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        let files = urls.compactMap { url -> PickedFile? in
            guard let data = try? Data(contentsOf: url) else { return nil }
            return PickedFile(name: url.lastPathComponent, bytes: KotlinByteArray.from(data: data))
        }
        onPicked(files)
    }
}

private final class DirectoryPickerDelegate: NSObject, UIDocumentPickerDelegate {
    let onPicked: (String) -> Void
    init(onPicked: @escaping (String) -> Void) { self.onPicked = onPicked }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard let url = urls.first else { return }
        let accessed = url.startAccessingSecurityScopedResource()
        onPicked(url.path)
        if accessed { url.stopAccessingSecurityScopedResource() }
    }
}

extension KotlinByteArray {
    static func from(data: Data) -> KotlinByteArray {
        let bytes = KotlinByteArray(size: Int32(data.count))
        data.withUnsafeBytes { raw in
            guard let base = raw.baseAddress else { return }
            for i in 0..<data.count {
                bytes.set(index: Int32(i), value: base.assumingMemoryBound(to: Int8.self)[i])
            }
        }
        return bytes
    }
}

@main
struct IOSApp: App {
    init() {
        IosHostHooks.shared.api = IosPlatformBridgeImpl()
        VPNManager.shared.loadManager()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .edgesIgnoringSafeArea(.all)
        }
    }
}
