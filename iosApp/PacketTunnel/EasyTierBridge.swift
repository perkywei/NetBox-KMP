import Foundation

// MARK: - EasyTier iOS C ABI (easytier-contrib/easytier-ios)

@_silgen_name("easytier_ios_configure_diagnostic_logging")
private func et_configure_diagnostic_logging(_ directory: UnsafePointer<CChar>?, _ enabled: Int32) -> Int32
@_silgen_name("easytier_ios_flush_diagnostic_logging")
private func et_flush_diagnostic_logging() -> Int32
@_silgen_name("easytier_ios_run_instance")
private func et_run_instance(_ toml: UnsafePointer<CChar>?) -> Int32
@_silgen_name("easytier_ios_retain_instances")
private func et_retain_instances(_ namesJson: UnsafePointer<CChar>?) -> Int32
@_silgen_name("easytier_ios_delete_instance")
private func et_delete_instance(_ name: UnsafePointer<CChar>?) -> Int32
@_silgen_name("easytier_ios_collect_network_infos")
private func et_collect_network_infos(_ maxLength: Int32) -> UnsafeMutablePointer<CChar>?
@_silgen_name("easytier_ios_call_json_rpc")
private func et_call_json_rpc(
    _ service: UnsafePointer<CChar>?,
    _ method: UnsafePointer<CChar>?,
    _ payload: UnsafePointer<CChar>?
) -> UnsafeMutablePointer<CChar>?
@_silgen_name("easytier_ios_last_error")
private func et_last_error() -> UnsafeMutablePointer<CChar>?
@_silgen_name("easytier_ios_free_string")
private func et_free_string(_ s: UnsafeMutablePointer<CChar>?)

private func etTakeString(_ ptr: UnsafeMutablePointer<CChar>?) -> String? {
    guard let ptr = ptr else { return nil }
    defer { et_free_string(ptr) }
    return String(cString: ptr)
}

private func etLastErrorMessage() -> String {
    etTakeString(et_last_error()) ?? "unknown error"
}

// MARK: - Manifest (written by the app, read by the extension)

struct EasyTierInstance {
    let name: String
    let toml: String
}

struct EasyTierManifest {
    let mode: String
    let primarySocksPort: Int32
    let magicDnsLink: Bool
    let magicDnsSuffix: String
    let cidrs: [String]
    let instances: [EasyTierInstance]

    static let mihomoMode = "mihomo"
    static let easyTierOnlyMode = "easytier_only"

    static func load(containerURL: URL?) -> EasyTierManifest? {
        guard let containerURL = containerURL else { return nil }
        let url = containerURL.appendingPathComponent("netbox/run/easytier_manifest.json")
        guard let data = try? Data(contentsOf: url),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        else { return nil }
        let mode = (obj["mode"] as? String) ?? mihomoMode
        let port = Int32((obj["primarySocksPort"] as? NSNumber)?.intValue ?? 0)
        let magic = (obj["magicDnsLink"] as? NSNumber)?.boolValue ?? false
        let suffix = (obj["magicDnsSuffix"] as? String) ?? "et.net"
        let cidrs = (obj["cidrs"] as? [Any])?.compactMap { $0 as? String } ?? []
        var instances: [EasyTierInstance] = []
        if let raw = obj["instances"] as? [[String: Any]] {
            for item in raw {
                if let name = item["name"] as? String,
                   let toml = item["toml"] as? String,
                   !name.isEmpty {
                    instances.append(EasyTierInstance(name: name, toml: toml))
                }
            }
        }
        return EasyTierManifest(
            mode: mode,
            primarySocksPort: port,
            magicDnsLink: magic,
            magicDnsSuffix: suffix,
            cidrs: cidrs,
            instances: instances
        )
    }
}

// MARK: - Runtime wrapper around the in-process EasyTier instances

final class EasyTierRuntime {
    static let shared = EasyTierRuntime()

    private let queue = DispatchQueue(label: "com.netbox.easytier.runtime")
    private var runningTomls: [String: String] = [:]
    private var primaryName: String?

    private var logDirectory: URL?
    private var lastRpcDebug = ""

    private init() {}

    func configureLogging(containerURL: URL?) {
        guard let containerURL = containerURL else { return }
        queue.sync {
            let logDir = containerURL.appendingPathComponent("netbox/logs", isDirectory: true)
            try? FileManager.default.createDirectory(at: logDir, withIntermediateDirectories: true)
            logDirectory = logDir
            _ = logDir.path.withCString { et_configure_diagnostic_logging($0, 1) }
        }
    }

    /// Appends a line to netbox/logs/easytier.log (visible in the app's Logs -> EasyTier tab).
    /// Deduplicated against the previous message so the 3s panel polling does not spam the file.
    private func debugLog(_ message: String) {
        guard message != lastRpcDebug else { return }
        lastRpcDebug = message
        guard let dir = logDirectory else { return }
        let url = dir.appendingPathComponent("easytier.log")
        let line = "[NetBox-RPC] \(message)\n"
        guard let data = line.data(using: .utf8) else { return }
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        if FileManager.default.fileExists(atPath: url.path),
           let handle = try? FileHandle(forWritingTo: url) {
            handle.seekToEndOfFile()
            handle.write(data)
            try? handle.close()
        } else {
            try? data.write(to: url)
        }
    }

    /// Starts/stops instances so the running set matches the manifest.
    /// Returns a human-readable error string ("" when everything succeeded).
    func reconcile(manifest: EasyTierManifest?) -> String {
        queue.sync {
            let instances = manifest?.instances ?? []
            var desired: [String: String] = [:]
            var order: [String] = []
            for inst in instances {
                desired[inst.name] = inst.toml
                if !order.contains(inst.name) { order.append(inst.name) }
            }

            // Stop instances that were removed or whose TOML changed.
            for name in Array(runningTomls.keys) {
                guard let current = runningTomls[name] else { continue }
                if desired[name] == nil || desired[name] != current {
                    _ = name.withCString { et_delete_instance($0) }
                    runningTomls.removeValue(forKey: name)
                }
            }

            var errors: [String] = []
            for name in order {
                guard let toml = desired[name] else { continue }
                if runningTomls[name] == toml { continue }
                let rc = toml.withCString { et_run_instance($0) }
                if rc == 0 {
                    runningTomls[name] = toml
                } else {
                    errors.append("\(name): \(etLastErrorMessage())")
                }
            }
            if let primary = order.first(where: { runningTomls[$0] != nil }) {
                primaryName = primary
            } else {
                primaryName = runningTomls.keys.sorted().first
            }
            return errors.joined(separator: "; ")
        }
    }

    func stopAll() {
        queue.sync {
            _ = et_retain_instances(nil)
            runningTomls.removeAll()
            primaryName = nil
            _ = et_flush_diagnostic_logging()
        }
    }

    func runningNames() -> [String] {
        queue.sync { runningTomls.keys.sorted() }
    }

    func statusJSON(mode: String, manifest: EasyTierManifest?) -> String {
        let names = runningNames()
        var obj: [String: Any] = [
            "running": !names.isEmpty,
            "names": names,
            "mode": mode,
        ]
        if let manifest = manifest {
            obj["socksPort"] = Int(manifest.primarySocksPort)
            obj["desired"] = manifest.instances.map { $0.name }
        }
        return jsonString(obj)
    }

    // MARK: Peer / route queries (RPC against the primary instance)

    /// Calls a management JSON RPC method. Returns the decoded object or an error string.
    private func callRPC(service: String, method: String, instanceName: String) -> (dict: [String: Any]?, error: String) {
        let payloadObj: [String: Any] = ["instance": ["instance_selector": ["name": instanceName]]]
        guard let payloadData = try? JSONSerialization.data(withJSONObject: payloadObj),
              let payload = String(data: payloadData, encoding: .utf8)
        else { return (nil, "failed to encode payload") }
        let response: String? = service.withCString { svc in
            method.withCString { meth in
                payload.withCString { body in
                    etTakeString(et_call_json_rpc(svc, meth, body))
                }
            }
        }
        guard let text = response else {
            return (nil, "native error: \(etLastErrorMessage())")
        }
        guard let data = text.data(using: .utf8),
              let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        else {
            return (nil, "unexpected response: \(String(text.prefix(200)))")
        }
        return (obj, "")
    }

    /// Builds the node list from ListRoute + ListPeer. Note: EasyTier v2.7.2's ListPeer
    /// leaves `my_info` empty, so rows come from `routes` merged with `peer_infos`.
    func peersJSON() -> String {
        queue.sync {
            guard let name = primaryName else {
                debugLog("peers skipped: no primary EasyTier instance")
                return "[]"
            }
            let routeCall = callRPC(service: "api.instance.PeerManageRpcService", method: "ListRoute", instanceName: name)
            let peerCall = callRPC(service: "api.instance.PeerManageRpcService", method: "ListPeer", instanceName: name)
            if !routeCall.error.isEmpty { debugLog("ListRoute(peers) failed: \(routeCall.error)") }
            if !peerCall.error.isEmpty { debugLog("ListPeer failed: \(peerCall.error)") }

            let routes = (routeCall.dict?["routes"] as? [[String: Any]]) ?? []
            let peerInfos = (peerCall.dict?["peer_infos"] as? [[String: Any]]) ?? []
            let myInfo = peerCall.dict?["my_info"] as? [String: Any]

            var out: [[String: Any]] = []
            var seenPeerIds = Set<Int>()

            if let my = myInfo {
                let rawIp = (my["ipv4_addr"] as? String) ?? ""
                let host = (my["hostname"] as? String) ?? ""
                let version = (my["version"] as? String) ?? ""
                let myPeerId = (my["peer_id"] as? NSNumber)?.intValue ?? 0
                if myPeerId > 0 { seenPeerIds.insert(myPeerId) }
                out.append([
                    "ipv4": rawIp.isEmpty ? "-" : rawIp,
                    "hostname": host.isEmpty ? (rawIp.isEmpty ? "local" : rawIp) : host,
                    "cost": "Local",
                    "latMs": "-",
                    "tunnelProto": "",
                    "natType": "",
                    "version": version,
                    "lossRate": "",
                    "rxBytes": "",
                    "txBytes": "",
                ])
            }

            for route in routes {
                let peerId = (route["peer_id"] as? NSNumber)?.intValue ?? 0
                let ip: String
                if let inet = parseIpv4Inet(route["ipv4_addr"]) {
                    ip = inet.prefix.map { "\(inet.ip)/\($0)" } ?? inet.ip
                } else {
                    ip = ""
                }
                let host = (route["hostname"] as? String) ?? ""
                let costNum = (route["cost"] as? NSNumber)?.intValue ?? 0
                let cost = costNum == 1 ? "p2p" : "relay(\(costNum))"
                let latency = (route["path_latency"] as? NSNumber)?.intValue ?? 0
                let latMs = latency > 0 ? String(format: "%.0f", Double(latency)) : "-"
                let version = (route["version"] as? String) ?? ""
                if peerId > 0 { seenPeerIds.insert(peerId) }
                out.append([
                    "ipv4": ip.isEmpty ? "-" : ip,
                    "hostname": host.isEmpty ? (ip.isEmpty ? "overlay-\(peerId)" : ip) : host,
                    "cost": cost,
                    "latMs": latMs,
                    "tunnelProto": "",
                    "natType": "",
                    "version": version.isEmpty ? "unknown" : version,
                    "lossRate": "",
                    "rxBytes": "",
                    "txBytes": "",
                ])
            }

            // Connected peers reported by ListPeer that have not showed up in the route table yet.
            for info in peerInfos {
                let peerId = (info["peer_id"] as? NSNumber)?.intValue ?? 0
                if peerId > 0 && seenPeerIds.contains(peerId) { continue }
                let direct = (info["directly_connected_conns"] as? [Any]) ?? []
                let conns = (info["conns"] as? [Any]) ?? []
                let cost = !direct.isEmpty ? "p2p" : (conns.isEmpty ? "peer" : "relay(\(conns.count))")
                if peerId > 0 { seenPeerIds.insert(peerId) }
                out.append([
                    "ipv4": "-",
                    "hostname": "peer-\(peerId)",
                    "cost": cost,
                    "latMs": "-",
                    "tunnelProto": "",
                    "natType": "",
                    "version": "",
                    "lossRate": "",
                    "rxBytes": "",
                    "txBytes": "",
                ])
            }

            if out.isEmpty {
                debugLog("peers empty: ListRoute err=[\(routeCall.error)] routes=\(routes.count); ListPeer err=[\(peerCall.error)] peer_infos=\(peerInfos.count) my_info=\(myInfo == nil ? "nil" : "present")")
            }
            return jsonString(out)
        }
    }

    func routesJSON() -> String {
        queue.sync {
            guard let name = primaryName else { return "[]" }
            let routeCall = callRPC(service: "api.instance.PeerManageRpcService", method: "ListRoute", instanceName: name)
            if !routeCall.error.isEmpty {
                debugLog("ListRoute(routes) failed: \(routeCall.error)")
                return "[]"
            }
            guard let routes = routeCall.dict?["routes"] as? [[String: Any]] else { return "[]" }

            var namesById: [Int: String] = [:]
            for route in routes {
                let peerId = (route["peer_id"] as? NSNumber)?.intValue ?? 0
                let ip = parseIpv4Inet(route["ipv4_addr"])?.ip ?? ""
                let host = (route["hostname"] as? String) ?? ""
                namesById[peerId] = host.isEmpty ? (ip.isEmpty ? "overlay-\(peerId)" : ip) : host
            }

            var out: [[String: Any]] = []
            for route in routes {
                let peerId = (route["peer_id"] as? NSNumber)?.intValue ?? 0
                let inet = parseIpv4Inet(route["ipv4_addr"])
                let ip = inet?.ip ?? "-"
                let host = (route["hostname"] as? String) ?? ""
                let display = host.isEmpty ? (ip == "-" ? "overlay-\(peerId)" : ip) : host
                let proxy = (route["proxy_cidrs"] as? [Any])?.compactMap { $0 as? String } ?? []
                let nextHopId = (route["next_hop_peer_id"] as? NSNumber)?.intValue ?? 0
                let nextHop: String
                if nextHopId != 0, nextHopId != peerId, let hop = namesById[nextHopId] {
                    nextHop = hop
                } else {
                    nextHop = "-"
                }
                let inetText: String
                if ip == "-" {
                    inetText = "-"
                } else if let prefix = inet?.prefix {
                    inetText = "\(ip)/\(prefix)"
                } else {
                    inetText = ip
                }
                out.append([
                    "ipv4": inetText,
                    "hostname": display,
                    "proxyCidrs": proxy.joined(separator: ", "),
                    "nextHop": nextHop,
                ])
            }
            return jsonString(out)
        }
    }

    func cidrsJSON() -> String {
        queue.sync {
            guard let name = primaryName else { return "[]" }
            let routeCall = callRPC(service: "api.instance.PeerManageRpcService", method: "ListRoute", instanceName: name)
            if !routeCall.error.isEmpty {
                debugLog("ListRoute(cidrs) failed: \(routeCall.error)")
                return "[]"
            }
            guard let routes = routeCall.dict?["routes"] as? [[String: Any]] else { return "[]" }
            var cidrs = Set<String>()
            for route in routes {
                if let inet = parseIpv4Inet(route["ipv4_addr"]) {
                    let raw = inet.prefix.map { "\(inet.ip)/\($0)" } ?? inet.ip
                    if let normalized = normalizeCidr(raw) { cidrs.insert(normalized) }
                }
                let proxy = (route["proxy_cidrs"] as? [Any])?.compactMap { $0 as? String } ?? []
                for item in proxy {
                    if let normalized = normalizeCidr(item) { cidrs.insert(normalized) }
                }
            }
            return jsonString(Array(cidrs).sorted())
        }
    }

    // MARK: Internals

    private func jsonString(_ obj: Any) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: obj),
              let text = String(data: data, encoding: .utf8)
        else { return "[]" }
        return text
    }

    private func parseIpv4Inet(_ raw: Any?) -> (ip: String, prefix: Int?)? {
        if let text = raw as? String {
            let parts = text.split(separator: "/")
            guard let ip = parts.first.map(String.init), !ip.isEmpty else { return nil }
            return (ip, parts.count > 1 ? Int(parts[1]) : nil)
        }
        guard let dict = raw as? [String: Any] else { return nil }
        var prefix: Int?
        if let n = dict["network_length"] as? NSNumber { prefix = n.intValue }
        var ip: String?
        if let addr = dict["address"] as? [String: Any] {
            if let n = addr["addr"] as? NSNumber {
                ip = ipv4FromUInt32(n.uint32Value)
            } else if let s = addr["addr"] as? String, let v = UInt32(s) {
                ip = ipv4FromUInt32(v)
            }
        } else if let s = dict["ipv4_addr"] as? String {
            let parts = s.split(separator: "/")
            if let first = parts.first, !first.isEmpty {
                return (String(first), parts.count > 1 ? Int(parts[1]) : prefix)
            }
        }
        guard let ipStr = ip else { return nil }
        return (ipStr, prefix)
    }

    private func ipv4FromUInt32(_ value: UInt32) -> String {
        "\((value >> 24) & 0xff).\((value >> 16) & 0xff).\((value >> 8) & 0xff).\(value & 0xff)"
    }

    private func normalizeCidr(_ raw: String) -> String? {
        let trimmed = raw.trimmingCharacters(in: CharacterSet(charactersIn: " \"'[]\t\r\n"))
        if trimmed.isEmpty || trimmed == "-" { return nil }
        let parts = trimmed.split(separator: "/")
        if parts.count > 2 { return nil }
        let ipStr = String(parts[0]).trimmingCharacters(in: .whitespaces)
        let prefix: Int
        if parts.count == 2 {
            guard let p = Int(parts[1].trimmingCharacters(in: .whitespaces)), (1...32).contains(p) else { return nil }
            prefix = p
        } else {
            prefix = 24
        }
        let octets = ipStr.split(separator: ".")
        guard octets.count == 4 else { return nil }
        var nums: [UInt32] = []
        for octet in octets {
            guard let v = UInt32(octet), v <= 255 else { return nil }
            nums.append(v)
        }
        if nums[0] == 127 { return nil }
        if nums[0] == 0 && nums[1] == 0 && nums[2] == 0 && nums[3] == 0 { return nil }
        let ipInt = (nums[0] << 24) | (nums[1] << 16) | (nums[2] << 8) | nums[3]
        let mask: UInt32 = (~UInt32(0)) << UInt32(32 - prefix)
        let net = ipInt & mask
        return "\((net >> 24) & 0xff).\((net >> 16) & 0xff).\((net >> 8) & 0xff).\(net & 0xff)/\(prefix)"
    }
}
