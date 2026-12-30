// Package core 是 MihomoKit 通过 gomobile 暴露给 Kotlin 的最小内核封装。
//
// 设计目标：宿主 App 自己创建 VpnService 的 TUN fd，然后把 fd、mihomo YAML 配置
// 和 home 目录交给 mihomo；控制面（external-controller）由宿主通过 loopback HTTP 访问。
package core

import (
	"fmt"
	"net/netip"
	"os"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/metacubex/mihomo/component/dialer"
	"github.com/metacubex/mihomo/component/process"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/hub/executor"
	"github.com/metacubex/mihomo/listener"
	LC "github.com/metacubex/mihomo/listener/config"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel/statistic"
	"github.com/metacubex/sing-tun"
)

// SocketProtector 由 Kotlin 侧实现（通常转调 VpnService.protect），
// 内核发起的每个出站 socket 都必须被保护，否则会重新进入 TUN 形成回环。
type SocketProtector interface {
	Protect(fd int) bool
}

// PackageNameResolver 由 Kotlin 侧实现：根据 uid 查询 Android 包名。
type PackageNameResolver interface {
	ResolvePackage(uid int) string
}

// SocketUidResolver 由 Kotlin 侧实现：通过 ConnectivityManager.getConnectionOwnerUid
// 查询连接所属 uid。protocol 使用 Linux IPPROTO 数值（TCP=6，UDP=17）。
type SocketUidResolver interface {
	ResolveUid(protocol int, sourceIp string, sourcePort int, targetIp string, targetPort int) int
}

const (
	// 需与 VpnController 中 VpnService.Builder 的地址保持一致。
	tunGateway4 = "172.19.0.1/30"
	tunGateway6 = "fdfe:dcba:9876::1/126"
	defaultMTU  = 9000
)

var (
	mu          sync.Mutex
	protect     SocketProtector
	pkgResolver PackageNameResolver
	uidResolver SocketUidResolver
	running     bool

	logMu    sync.Mutex
	logLines []string
	logFile  *os.File
)

// init 启动后台日志采集，保留最近的 warning/error 供宿主诊断
// （hub.ApplyConfig 不会把 TUN 等内部错误返回给调用方）。
func init() {
	go func() {
		for ev := range log.Subscribe() {
			appendLogEvent(ev)
		}
	}()
}

func appendLogEvent(ev log.Event) {
	if ev.LogLevel < log.WARNING {
		return
	}
	line := ev.Type() + ": " + ev.Payload
	logMu.Lock()
	logLines = append(logLines, line)
	if len(logLines) > 30 {
		logLines = logLines[len(logLines)-30:]
	}
	if logFile != nil {
		_, _ = fmt.Fprintln(logFile, line)
	}
	logMu.Unlock()
}

// SetLogFile 将内核 warning/error 日志追加写入指定文件（传空字符串关闭）。
func SetLogFile(path string) {
	logMu.Lock()
	defer logMu.Unlock()
	if logFile != nil {
		_ = logFile.Close()
		logFile = nil
	}
	if path == "" {
		return
	}
	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o600)
	if err == nil {
		logFile = f
	}
}

// collectLogs 从订阅里取出当前已缓存的日志事件（用于同步的启动阶段诊断）。
func collectLogs(sub <-chan log.Event) {
	for {
		select {
		case ev, ok := <-sub:
			if !ok {
				return
			}
			appendLogEvent(ev)
		default:
			return
		}
	}
}

// RecentLogs 返回最近的内核 warning/error 日志（每行一条）。
func RecentLogs() string {
	logMu.Lock()
	defer logMu.Unlock()
	return strings.Join(logLines, "\n")
}

func clearLogs() {
	logMu.Lock()
	logLines = nil
	logMu.Unlock()
}

// SetProtect 设置出站 socket 保护回调；传 nil 取消。
func SetProtect(p SocketProtector) {
	mu.Lock()
	defer mu.Unlock()
	setProtectLocked(p)
}

func setProtectLocked(p SocketProtector) {
	protect = p
	if p == nil {
		dialer.DefaultSocketHook = nil
		return
	}
	dialer.DefaultSocketHook = func(network, address string, conn syscall.RawConn) error {
		return conn.Control(func(fd uintptr) {
			p.Protect(int(fd))
		})
	}
}

// SetPackageResolver 设置 uid -> 包名 解析回调（由宿主用 PackageManager 实现）。
func SetPackageResolver(r PackageNameResolver) {
	mu.Lock()
	defer mu.Unlock()
	pkgResolver = r
}

// SetSocketUidResolver 设置连接五元组 -> uid 的解析回调。
func SetSocketUidResolver(r SocketUidResolver) {
	mu.Lock()
	defer mu.Unlock()
	uidResolver = r
}

func applyUidResolverLocked() {
	r := uidResolver
	if r == nil {
		process.AndroidUidResolver = nil
		return
	}
	process.AndroidUidResolver = func(network string, srcIP netip.Addr, srcPort int, dstIP netip.Addr, dstPort int) (uint32, error) {
		// For fake-ip connections mihomo clears metadata.DstIP, so tunnel.go passes
		// the original fake-ip saved in OriginalDstIP; fall back to dstIP otherwise.
		if !dstIP.IsValid() {
			return 0, fmt.Errorf("destination ip unavailable")
		}
		protocol := 6 // IPPROTO_TCP
		if strings.HasPrefix(network, "udp") {
			protocol = 17 // IPPROTO_UDP
		}
		uid := r.ResolveUid(protocol, srcIP.String(), srcPort, dstIP.String(), dstPort)
		if uid <= 0 {
			return 0, fmt.Errorf("owner uid not found")
		}
		return uint32(uid), nil
	}
}

func applyPackageResolverLocked() {
	r := pkgResolver
	if r == nil {
		process.DefaultPackageNameResolver = nil
		return
	}
	process.DefaultPackageNameResolver = func(metadata *C.Metadata) (string, error) {
		if metadata.Uid == 0 {
			return "", fmt.Errorf("uid unavailable for %s", metadata.String())
		}
		pkg := r.ResolvePackage(int(metadata.Uid))
		if pkg == "" {
			return "", fmt.Errorf("package not found for uid %d", metadata.Uid)
		}
		return pkg, nil
	}
}

// Version 返回编译进二进制的 mihomo 版本号。
func Version() string {
	return C.Version
}

// Start 解析 YAML 配置并在给定 TUN fd 上启动 mihomo。
// 返回空字符串表示成功，否则返回错误描述。TUN 相关参数在这里强制覆盖，
// 不信任 YAML 中的 tun 段，避免 Android 上启用 auto-route/strict-route 导致失败。
func Start(homeDir, configYAML string, fd int, enableIPv6 bool, mtu int) (ret string) {
	mu.Lock()
	defer mu.Unlock()

	defer func() {
		if r := recover(); r != nil {
			ret = fmt.Sprintf("mihomo core panicked: %v", r)
		}
	}()

	if fd <= 0 {
		return "invalid tun file descriptor"
	}
	if !tun.WithGVisor {
		return "mihomo was built without gvisor support (missing -tags with_gvisor)"
	}
	if mtu <= 0 {
		mtu = defaultMTU
	}

	if running {
		shutdownLocked()
	}

	applyPackageResolverLocked()
	applyUidResolverLocked()
	C.SetHomeDir(homeDir)
	cfg, err := executor.ParseWithBytes([]byte(configYAML))
	if err != nil {
		return "parse config: " + err.Error()
	}

	tunStack := C.TunMips
	if b, err := os.ReadFile(homeDir + "/tun_stack.txt"); err == nil {
		switch strings.TrimSpace(string(b)) {
		case "gvisor":
			tunStack = C.TunGvisor
		case "mixed":
			tunStack = C.TunMixed
		case "system":
			tunStack = C.TunSystem
		case "mips":
			tunStack = C.TunMips
		}
	}
	tunConf := LC.Tun{
		Enable:              true,
		FileDescriptor:      fd,
		Stack:               tunStack,
		AutoRoute:           false,
		AutoDetectInterface: false,
		DNSHijack:           []string{"any:53"},
		Inet4Address:        []netip.Prefix{netip.MustParsePrefix(tunGateway4)},
		MTU:                 uint32(mtu),
		UDPTimeout:          300,
	}
	if enableIPv6 {
		tunConf.Inet6Address = []netip.Prefix{netip.MustParsePrefix(tunGateway6)}
	}
	cfg.General.Tun = tunConf
	// Android 非 root 无法使用 redir/tproxy 监听
	cfg.General.RedirPort = 0
	cfg.General.TProxyPort = 0

	clearLogs()
	sub := log.Subscribe()
	// hub.ApplyConfig 会同时重建 external-controller 与内核。
	hub.ApplyConfig(cfg)
	time.Sleep(30 * time.Millisecond)
	collectLogs(sub)
	log.UnSubscribe(sub)
	if !listener.GetTunConf().Enable {
		logs := RecentLogs()
		if logs == "" {
			logs = "no kernel log captured"
		}
		shutdownLocked()
		return "TUN listener failed to start: " + logs
	}
	running = true
	return ""
}

// Stop 停止内核并清理监听与连接。
func Stop() {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()
}

func stopLocked() {
	if !running {
		return
	}
	shutdownLocked()
}

func shutdownLocked() {
	executor.Shutdown()
	statistic.DefaultManager.Range(func(c statistic.Tracker) bool {
		_ = c.Close()
		return true
	})
	running = false
}

// Reset 用于进程内清理（服务销毁时调用）。
func Reset() {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()
	setProtectLocked(nil)
}
