// Package wgbridge exposes the mihomo core to Android through gomobile bind.
// The desktop build runs mihomo as a sidecar process; Android has no such
// luxury (no exec of arbitrary binaries in app storage), so the same core is
// compiled in and driven from a VpnService-owned TUN file descriptor.
package wgbridge

import (
	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/hub/executor"
)

// Start parses and applies a complete mihomo config. The caller is expected to
// have already created the TUN device and put its descriptor in
// tun.file-descriptor; mihomo then owns the stack on that descriptor.
func Start(config []byte) error {
	return hub.Parse(config)
}

// Stop tears the whole core down: listeners, TUN, outbounds, statistics.
func Stop() {
	executor.Shutdown()
}

// Version is shown in the Android about page next to the client version.
func Version() string {
	return constant.Version
}
