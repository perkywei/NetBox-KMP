// Package bridge exposes a gomobile-compatible API around the Mihomo core for
// the NetBox iOS Network Extension (NEPacketTunnelProvider).
package bridge

import (
	"fmt"
	"net"
	"os"
	"path/filepath"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"time"

	"github.com/metacubex/mihomo/component/process"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/hub/executor"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel/statistic"
	"gopkg.in/yaml.v3"

	// Required by gomobile gobind at build time.
	_ "golang.org/x/mobile/bind"
)

const (
	defaultTunDNS     = "198.18.0.2:53"
	defaultMixedPort  = 7890
	defaultController = "127.0.0.1:9090"
	memoryLimitBytes  = 24 << 20 // 24 MiB soft limit, Network Extension has a ~50 MiB jetsam cap
	easyTierProxyName = "NetBox-EasyTier"
)

var (
	easyTierMu        sync.Mutex
	easyTierSocksPort int32
	easyTierCIDRs     []string
	easyTierMagicDNS  bool
	easyTierDNSSuffix = "et.net"
)

// SetEasyTierProxy configures the local EasyTier SOCKS5 proxy that is injected into the
// next Mihomo runtime config. Port <= 0 disables the injection.
func SetEasyTierProxy(port int32, cidrsCsv string, magicDnsLink bool, suffix string) {
	easyTierMu.Lock()
	defer easyTierMu.Unlock()
	easyTierSocksPort = port
	easyTierCIDRs = easyTierCIDRs[:0]
	for _, raw := range strings.Split(cidrsCsv, ",") {
		if c := strings.TrimSpace(raw); c != "" {
			easyTierCIDRs = append(easyTierCIDRs, c)
		}
	}
	easyTierMagicDNS = magicDnsLink
	s := strings.TrimPrefix(strings.TrimSpace(suffix), ".")
	if s == "" {
		s = "et.net"
	}
	easyTierDNSSuffix = s
	bridgeLog("SetEasyTierProxy port=%d cidrs=%d magicDns=%v suffix=%s", port, len(easyTierCIDRs), magicDnsLink, s)
}

// applyEasyTierProxy adds a local SOCKS5 proxy entry plus rules pointing EasyTier
// subnets at it. Rules are prepended so they win over the profile's MATCH rule.
func applyEasyTierProxy(root map[string]any, dnsMap map[string]any) {
	easyTierMu.Lock()
	port := easyTierSocksPort
	cidrs := append([]string(nil), easyTierCIDRs...)
	magic := easyTierMagicDNS
	suffix := easyTierDNSSuffix
	easyTierMu.Unlock()
	if port <= 0 {
		return
	}

	proxies, _ := root["proxies"].([]any)
	kept := make([]any, 0, len(proxies)+1)
	for _, p := range proxies {
		if m, ok := p.(map[string]any); ok {
			if name, _ := m["name"].(string); name == easyTierProxyName {
				continue
			}
		}
		kept = append(kept, p)
	}
	kept = append(kept, map[string]any{
		"name":   easyTierProxyName,
		"type":   "socks5",
		"server": "127.0.0.1",
		"port":   int(port),
		"udp":    true,
	})
	root["proxies"] = kept

	extra := make([]any, 0, len(cidrs)+1)
	for _, cidr := range cidrs {
		extra = append(extra, "IP-CIDR,"+cidr+","+easyTierProxyName+",no-resolve")
	}
	if magic {
		extra = append(extra, "DOMAIN-SUFFIX,"+suffix+","+easyTierProxyName)
	}
	if len(extra) > 0 {
		existing, _ := root["rules"].([]any)
		rules := make([]any, 0, len(extra)+len(existing))
		rules = append(rules, extra...)
		for _, r := range existing {
			if s, ok := r.(string); ok && strings.Contains(s, easyTierProxyName) {
				continue
			}
			rules = append(rules, r)
		}
		root["rules"] = rules
	}
	if magic {
		filter, _ := dnsMap["fake-ip-filter"].([]any)
		entry := "+." + suffix
		found := false
		for _, f := range filter {
			if s, ok := f.(string); ok && s == entry {
				found = true
				break
			}
		}
		if !found {
			filter = append(filter, entry)
		}
		dnsMap["fake-ip-filter"] = filter
		root["dns"] = dnsMap
	}
}

var (
	mu          sync.Mutex
	running     bool
	tunFdGlobal int32 = -1
	logFile     *os.File
	logFileMu   sync.Mutex
	logSubOnce  sync.Once
)

func init() {
	// Keep the Go runtime small inside the iOS Network Extension process.
	debug.SetGCPercent(10)
	debug.SetMemoryLimit(memoryLimitBytes)
	runtime.GOMAXPROCS(1)
	go func() {
		ticker := time.NewTicker(15 * time.Second)
		for range ticker.C {
			runtime.GC()
			debug.FreeOSMemory()
		}
	}()
}

func bridgeLog(format string, args ...any) {
	logFileMu.Lock()
	defer logFileMu.Unlock()
	if logFile != nil {
		fmt.Fprintf(logFile, "[Bridge] %s %s\n",
			time.Now().Format("2006-01-02 15:04:05"), fmt.Sprintf(format, args...))
	}
}

// SetHomeDir configures the Mihomo home directory (geo data, cache, config.yaml).
func SetHomeDir(path string) {
	C.SetHomeDir(path)
	C.SetConfig(filepath.Join(path, "config.yaml"))
	bridgeLog("home dir set: %s", path)
}

// SetLogFile redirects engine and bridge logs to the given file path (append mode).
// The directory must already exist.
func SetLogFile(path string) error {
	logFileMu.Lock()
	if logFile != nil {
		_ = logFile.Close()
	}
	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0644)
	if err != nil {
		logFileMu.Unlock()
		return fmt.Errorf("open log file: %w", err)
	}
	logFile = f
	logFileMu.Unlock()

	logSubOnce.Do(func() {
		sub := log.Subscribe()
		go func() {
			for event := range sub {
				logFileMu.Lock()
				if logFile != nil {
					fmt.Fprintf(logFile, "%s [Mihomo/%s] %s\n",
						time.Now().Format("2006-01-02 15:04:05"), event.LogLevel, event.Payload)
				}
				logFileMu.Unlock()
			}
		}()
	})
	bridgeLog("log file opened: %s", path)
	return nil
}

// SetTUNFd stores the utun file descriptor created by NEPacketTunnelProvider.
// Must be called before StartWithExternalController.
func SetTUNFd(fd int32) error {
	if fd <= 0 {
		return fmt.Errorf("invalid tun file descriptor: %d", fd)
	}
	mu.Lock()
	tunFdGlobal = fd
	mu.Unlock()
	bridgeLog("SetTUNFd: fd=%d", fd)
	return nil
}

// UpdateLogLevel updates engine log level: debug/info/warning/error/silent.
func UpdateLogLevel(level string) {
	if lv, ok := log.LogLevelMapping[level]; ok {
		log.SetLevel(lv)
	}
}

func mergeRuntimeConfig(homeDir string, fd int32, addr, secret string) (string, error) {
	srcPath := filepath.Join(homeDir, "config.yaml")
	raw, err := os.ReadFile(srcPath)
	if err != nil {
		return "", fmt.Errorf("read config.yaml: %w", err)
	}

	var root map[string]any
	if err := yaml.Unmarshal(raw, &root); err != nil {
		return "", fmt.Errorf("parse config.yaml: %w", err)
	}
	if root == nil {
		root = map[string]any{}
	}

	tun, _ := root["tun"].(map[string]any)
	if tun == nil {
		tun = map[string]any{}
	}
	tun["enable"] = true
	tun["stack"] = "gvisor"
	if fd > 0 {
		tun["file-descriptor"] = int(fd)
	}
	tun["auto-route"] = false
	tun["auto-detect-interface"] = false
	tun["dns-hijack"] = []string{defaultTunDNS}
	delete(tun, "inet6-address")
	root["tun"] = tun

	root["external-controller"] = addr
	if secret != "" {
		root["secret"] = secret
	} else {
		delete(root, "secret")
	}

	if _, hasMixed := root["mixed-port"]; !hasMixed {
		if _, hasPort := root["port"]; !hasPort {
			root["mixed-port"] = defaultMixedPort
		}
	}

	dnsMap, _ := root["dns"].(map[string]any)
	if dnsMap == nil {
		dnsMap = map[string]any{}
	}
	if enabled, _ := dnsMap["enable"].(bool); !enabled {
		dnsMap["enable"] = true
		if _, ok := dnsMap["enhanced-mode"]; !ok {
			dnsMap["enhanced-mode"] = "fake-ip"
		}
		if _, ok := dnsMap["fake-ip-range"]; !ok {
			dnsMap["fake-ip-range"] = "198.18.0.1/16"
		}
		if _, ok := dnsMap["default-nameserver"]; !ok {
			dnsMap["default-nameserver"] = []string{"223.5.5.5", "119.29.29.29"}
		}
		if _, ok := dnsMap["nameserver"]; !ok {
			dnsMap["nameserver"] = []string{
				"https://dns.alidns.com/dns-query",
				"https://doh.pub/dns-query",
			}
		}
	}
	root["dns"] = dnsMap

	applyEasyTierProxy(root, dnsMap)

	out, err := yaml.Marshal(root)
	if err != nil {
		return "", fmt.Errorf("marshal runtime config: %w", err)
	}
	runtimePath := filepath.Join(homeDir, "runtime.yaml")
	if err := os.WriteFile(runtimePath, out, 0600); err != nil {
		return "", fmt.Errorf("write runtime.yaml: %w", err)
	}
	return runtimePath, nil
}

// StartWithExternalController starts the Mihomo engine with the TUN fd and REST API.
func StartWithExternalController(addr, secret string) error {
	mu.Lock()
	defer mu.Unlock()
	if running {
		return fmt.Errorf("proxy is already running")
	}
	if addr == "" {
		addr = defaultController
	}
	homeDir := C.Path.HomeDir()
	if _, err := os.Stat(filepath.Join(homeDir, "config.yaml")); err != nil {
		return fmt.Errorf("config.yaml not found in %s", homeDir)
	}
	bridgeLog("StartWithExternalController addr=%s tunFd=%d", addr, tunFdGlobal)

	runtimePath, err := mergeRuntimeConfig(homeDir, tunFdGlobal, addr, secret)
	if err != nil {
		bridgeLog("merge config failed: %v", err)
		return err
	}
	C.SetConfig(runtimePath)

	cfg, err := executor.Parse()
	if err != nil {
		bridgeLog("parse config failed: %v", err)
		return fmt.Errorf("failed to parse config: %w", err)
	}
	runtime.GC()
	debug.FreeOSMemory()

	cfg.General.FindProcessMode = process.FindProcessOff
	cfg.General.GeoAutoUpdate = false
	cfg.Controller.ExternalController = addr
	cfg.Controller.Secret = secret
	dashDir := filepath.Join(homeDir, "dashboard")
	if st, err := os.Stat(dashDir); err == nil && st.IsDir() {
		cfg.Controller.ExternalUI = dashDir
	}

	cfg.General.Tun.Enable = true
	cfg.General.Tun.Stack = C.TunGvisor
	cfg.General.Tun.FileDescriptor = int(tunFdGlobal)
	cfg.General.Tun.AutoRoute = false
	cfg.General.Tun.AutoDetectInterface = false
	cfg.General.Tun.Inet6Address = nil
	cfg.General.Tun.DNSHijack = []string{defaultTunDNS}

	hub.ApplyConfig(cfg)
	runtime.GC()
	debug.FreeOSMemory()

	running = true
	bridgeLog("Mihomo engine started")
	log.Infoln("NetBox: Mihomo engine started, controller=%s tunFd=%d", addr, tunFdGlobal)
	return nil
}

// StartProxy starts the engine using the default external controller address.
func StartProxy() error {
	return StartWithExternalController(defaultController, "")
}

// StopProxy stops the engine and releases listeners / TUN resources.
func StopProxy() {
	mu.Lock()
	defer mu.Unlock()
	if !running {
		return
	}
	bridgeLog("StopProxy called")
	executor.Shutdown()
	running = false
	bridgeLog("Mihomo engine stopped")
	runtime.GC()
	debug.FreeOSMemory()
}

// IsRunning reports whether the engine is active.
func IsRunning() bool {
	mu.Lock()
	defer mu.Unlock()
	return running
}

// ForceGC returns Go heap memory to the OS.
func ForceGC() {
	runtime.GC()
	debug.FreeOSMemory()
}

// Version returns the embedded Mihomo core version.
func Version() string {
	return C.Version
}

// GetUploadTraffic returns total uploaded bytes since engine start.
func GetUploadTraffic() int64 {
	return statistic.DefaultManager.Snapshot().UploadTotal
}

// GetDownloadTraffic returns total downloaded bytes since engine start.
func GetDownloadTraffic() int64 {
	return statistic.DefaultManager.Snapshot().DownloadTotal
}

// TestDirectTCP checks whether the extension can open an outbound TCP connection.
func TestDirectTCP(host string, port int32) string {
	addr := fmt.Sprintf("%s:%d", host, port)
	start := time.Now()
	conn, err := net.DialTimeout("tcp", addr, 5*time.Second)
	elapsed := time.Since(start)
	if err != nil {
		return fmt.Sprintf("FAIL after %v: %v", elapsed, err)
	}
	_ = conn.Close()
	return fmt.Sprintf("OK: connected to %s in %v", addr, elapsed)
}
