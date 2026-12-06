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
	"fmt"
	"os"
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
	logPath    string
	logFile    *os.File
)

// capture subscribes to the core logger once, keeping the newest lines in a
// small ring buffer so the Android side can read back what happened during
// start (mihomo logs TUN failures without failing hub.Parse).
// SetLogFile mirrors the core log to a file, so a crash that takes the
// process down still leaves the last lines behind for the next launch.
func SetLogFile(path string) {
	logMu.Lock()
	logPath = path
	logMu.Unlock()
}

func capture() {
	logMu.Lock()
	defer logMu.Unlock()
	if logStarted {
		return
	}
	logStarted = true
	if logPath != "" {
		// Append, never truncate. The Kotlin side empties the file and writes
		// its one-line config summary *before* Start, so truncating here would
		// erase that summary; and O_TRUNC left the handle at a stale offset on
		// a reconnect in the same process, which made the next run's tail land
		// past the new EOF. O_APPEND keeps both writes in order.
		if f, err := os.OpenFile(logPath, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o600); err == nil {
			logFile = f
		}
	}
	ch := log.Subscribe()
	go func() {
		for e := range ch {
			line := e.LogLevel.String() + " " + e.Payload
			logMu.Lock()
			if logFile != nil {
				logFile.WriteString(line + "\n")
			}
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
func Start(config []byte) (err error) {
	capture()
	logf("start: %d bytes of config", len(config))
	// A panic in the parser would otherwise take the whole :core process down
	// and read to the UI as "the system reclaimed the kernel" with no reason.
	defer func() {
		if r := recover(); r != nil {
			err = fmt.Errorf("内核构建失败：%v", r)
			logf("start: panic %v", r)
		}
	}()
	if err = hub.Parse(config); err != nil {
		logf("start: refused: %v", err)
		return err
	}
	logf("start: core running")
	return nil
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
