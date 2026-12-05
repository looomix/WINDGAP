# bridge — the mihomo core, compiled into the app

Desktop keeps mihomo as a sidecar process. Android cannot exec a binary from
app-private storage, so the same core is compiled in with `gomobile bind` and
driven from a `VpnService`-owned TUN descriptor.

`app/libs/wgbridge.aar` is the build product. It is committed because the build
needs an NDK plus a full `mihomo` compile, which CI here does not have.

## Layout

| file | role |
| --- | --- |
| `bridge.go` | the exported surface: `Start(config []byte) error`, `Stop()`, `Version() string` |
| `tools.go` | pins `golang.org/x/mobile/bind` in the module graph; gomobile refuses to run without it |
| `go.mod`, `go.sum` | pinned to the mihomo release the desktop build ships |

## Rebuild

Needs Go 1.26+, JDK 17, Android SDK and NDK r26d:

```bash
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK_HOME=/path/to/android-ndk-r26d
export PATH="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH"

gomobile init
gomobile bind -tags "with_gvisor,cmfa" -target=android/arm64 -androidapi 24 -o app/libs/wgbridge.aar .
```

Add `-target=android/arm,android/arm64,android/amd64` for the other ABIs.

`-tags "with_gvisor,cmfa"` are both required. The config asks for `tun.stack: gvisor`,
and a bind without the tag still compiles, still parses the config and still
opens the proxy port -- only the packet device never comes up. mihomo logs
`Start TUN listening error: gVisor is not included in this build` and keeps
running, so the app reports "connected" while every socket is black-holed.
The app now reads the core log back after start (`Wgbridge.drainLogs`) and
shows that line as a failure.

The `cmfa` tag matters on its own: without it mihomo starts its internal
Android package manager, which opens `/data/system/packages.xml`; an ordinary
third-party app has no permission for that file, so the TUN aborts with
`build android rules: read packages list: open /data/system/packages.xml:
permission denied`. `cmfa` skips that internal scanner (package-name rules are
not used by this app anyway) in the same way CMFA embeds on Android do. The
output name must stay `wgbridge.aar` — `app/build.gradle.kts` links it by path.

gomobile's Java side needs `net.java.dev.jna:jna:5.13.0@aar` on the compile
classpath; Gradle already declares it.

## What the core does with the descriptor

`Start` is handed a complete mihomo config whose `tun` block carries
`file-descriptor` (built by `core/KernelConfig.kt`). mihomo takes over the packet
stack on that descriptor: no `auto-route`, no interface of its own, because the
descriptor is already routed by the system.

The app's own package is excluded from the tunnel (`addDisallowedApplication`).
The core's upstream sockets live in this process; capturing them would feed
traffic back into the interface it just left.
