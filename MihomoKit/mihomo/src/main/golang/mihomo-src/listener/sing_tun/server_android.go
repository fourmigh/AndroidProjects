//go:build android && !cmfa

// Nudgelane patch: upstream mihomo on Android initializes sing-tun's
// PackageManager by reading /data/system/packages.xml, which is not readable
// for a normal VPN app and makes TUN listener creation fail with
// "build android rules: read packages list: permission denied".
// We skip that package manager entirely; process/package resolution is provided
// by the host through process.DefaultPackageNameResolver (see core.go).

package sing_tun

import "github.com/metacubex/sing-tun"

func (l *Listener) buildAndroidRules(tunOptions *tun.Options) error {
	return nil
}
