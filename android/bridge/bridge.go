// Package wgbridge exposes the mihomo core to Android through gomobile bind.
// The desktop build runs mihomo as a sidecar process; Android has no such
// luxury (no exec of arbitrary binaries in app storage), so the same core is
// compiled in and driven from a VpnService-owned TUN file descriptor.
//
// Build note: the TUN stack is gVisor, so the bind MUST be compiled with
// -tags with_gvisor. Without that tag mihomo still parses the config, still
// opens the proxy port and still reports success; only the packet device is
// missing, which reads to the app as "connected" while every socket is
// black-holed.
package wgbridge

import (
	"strings"
	"sync"

	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/hub/executor"
	"github.com/metacubex/mihomo/log"
)

const logLimit = 400

var (
	logMu      sync.Mutex
	logBuffer  []string
	logStarted bool
)

// capture subscribes to the core logger once, keeping the newest lines in a
// small ring buffer so the Android side can read back what happened during
// start (mihomo logs TUN failures without failing hub.Parse).
func capture() {
	logMu.Lock()
	defer logMu.Unlock()
	if logStarted {
		return
	}
	logStarted = true
	ch := log.Subscribe()
	go func() {
		for e := range ch {
			line := e.LogLevel.String() + " " + e.Payload
			logMu.Lock()
			if len(logBuffer) == logLimit {
				logBuffer = append(logBuffer[:0], logBuffer[1:]...)
			}
			logBuffer = append(logBuffer, line)
			logMu.Unlock()
		}
	}()
}

// Start parses and applies a complete mihomo config. The caller is expected to
// have already created the TUN device and put its descriptor in
// tun.file-descriptor; mihomo then owns the stack on that descriptor.
func Start(config []byte) error {
	capture()
	return hub.Parse(config)
}

// Stop tears the whole core down: listeners, TUN, outbounds, statistics.
func Stop() {
	executor.Shutdown()
}

// DrainLogs returns everything the core logged since the previous call and
// empties the buffer. The Android side polls this right after Start to catch
// "Start TUN listening error: ...", which mihomo logs but does not return.
func DrainLogs() string {
	logMu.Lock()
	defer logMu.Unlock()
	out := strings.Join(logBuffer, "\n")
	logBuffer = nil
	return out
}

// Version is shown in the Android about page next to the client version.
func Version() string {
	return constant.Version
}
