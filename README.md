# WINDGAP · 风隙

一个自己用的网络隧道客户端。桌面端（Windows，Go + `lxn/walk` 自绘界面）与移动端（Android，Kotlin + Jetpack Compose）各自独立实现，共用同一套视觉语言：深松绿 + 奶白、4 dp 切角、Barlow 字阶。

![浅色主题首页](docs/screenshots/home-light.png)

## 它能做什么

**桌面端（Windows）**

- WARP 端点扫描：两阶段探测（TCP 可达 + 隧道内握手），按延迟排序
- 隧道：WireGuard / AmneziaWG / MASQUE / MASQUE-H2，支持 WARP-in-WARP 嵌套
- 出口：原生 WARP、Psiphon、VPN Gate 三类出口可切换，失败自动回退
- 接管方式：系统代理、TUN 全局，或按分流预设/自定义域名规则走代理
- 一屏看清出口 IP、国家、延迟、实时上下行曲线
- 中英双语、浅色/深色/跟随系统、便携模式（配置与日志都在 exe 同目录）

**Android 端**

- 同一套 WARP 闭环：注册设备 → 生成 `wg-quick` → 官方 WireGuard 隧道库建链
- 自动换路：端口按 2408 / 500 / 1701 / 4500 回退，接入点从选中的扩散到其他 anycast 地址；上次成功的 `host:port` 置顶，总预算 10 次
- 握手确认：接口 UP 不算成功，必须拿到一次真实握手才进入「已连通」
- 多身份：本地保存多台 WARP 设备身份，全部路径失败且过半时自动换一个继续
- 导入身份：粘贴 `wg-quick` 文本或导出的 JSON；也可以手动填 `host:port`
- 测速：对候选接入点做 TCP 往返计时，显示毫秒，一键切到最快
- 内核模式：内置 mihomo（gomobile 编译进 APK），在 VpnService 的 TUN 上接管全局流量，可用分流预设与 fake-ip DNS；默认仍是 WARP 直连引擎，两者可切换
- 切网重建：Wi-Fi ↔ 蜂窝切换后保留会话计时重建隧道
- 日志可筛选、可复制，诊断信息一键拷出

两端都只在你自己的设备上配置一条加密隧道，不提供也不代理任何服务器资源。

## 快速开始

**Windows**：到 [Releases](https://github.com/looomix/windgap/releases) 下载 `WINDGAP.x.y.z.zip`，整包解压到任意可写目录（不要只把 exe 拎出来），双击 `WINDGAP\windgap.exe`，点左侧「连接」。包里已带 mihomo 内核与 Geo 数据库，首次连接不需要另外下载。

**Android**：下载对应 ABI 的 `app-*.apk`（不确定就装 `universal`），侧载安装。首次连接会依次请求通知权限与系统 VPN 授权。

## 构建

桌面端（Go 1.25+，Windows）：

```powershell
go build -o windgap.exe .          # 开发构建，会提示内核缺失，可在设置页下载
.\pack.ps1 -Version 1.1.0          # 出便携包：dist\WINDGAP.1.1.0.zip
```

Android（JDK 17、Android SDK 35、Gradle 8.9）：

```bash
cd android
echo "sdk.dir=/path/to/android-sdk" > local.properties
gradle :app:testDebugUnitTest :app:assembleDebug
```

## 自动构建

仓库带三套 GitHub Actions：

- `ci.yml`：推送 `main` 或 PR 时在 Windows runner 上跑 `go test ./...`、`go vet`、`go build`
- `release.yml`：推送 `v*` 标签时下载内核与 Geo 数据、打包便携包、生成 `SHA256SUMS.txt` 并发布到 Releases
- `android.yml`：`android/` 有改动时跑单测并构建按 ABI 拆分的 debug APK，作为 artifact 上传

发版即打标签：

```powershell
git tag v1.1.0
git push origin v1.1.0
```

## 目录

```
windgap/
├── gui_theme_windows.go       配色、主题、圆角常量
├── gui_shell_windows.go       顶栏、页面外框、背景
├── gui_page_home2_windows.go  首页两栏布局与连接键
├── gui_page_*.go              模式 / 设置 / 日志 / 关于
├── internal/core/             mihomo 编排与连接状态机
├── android/                   Android 客户端（Kotlin + Compose）
├── assets/icon/               图标母版与各尺寸导出
├── tools/mklogo/              品牌图标生成器
└── docs/DESIGN.md             视觉规范：色板、字阶、间距、组件
```

## 许可与致谢

本项目以 **GPL-3.0** 发布，全文见 [LICENSE](LICENSE)。打包进便携包的第三方二进制，其许可证随包附带于 `licenses/`，逐项声明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

设计与实现过程中参考、依赖或直接打包了下列项目，逐一注明出处：

| 项目 | 在这里的角色 | 许可 |
|---|---|---|
| [lxn/walk](https://github.com/lxn/walk) | Windows 原生 GUI 框架，界面自绘的底座 | BSD-3-Clause |
| [lxn/win](https://github.com/lxn/win) | Win32 API 绑定 | BSD-3-Clause |
| [MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo) | 运行时内核，代理协议与 TUN 由它承担 | GPL-3.0 |
| [MetaCubeX/meta-rules-dat](https://github.com/MetaCubeX/meta-rules-dat) | `geosite.dat` / `geoip.metadb` 分流数据库 | GPL-3.0 |
| [Psiphon-Labs/psiphon-tunnel-core](https://github.com/Psiphon-Labs/psiphon-tunnel-core) | Psiphon 出口，独立进程 + 本地 SOCKS5 | GPL-3.0 |
| [vernette/warpscout](https://github.com/vernette/warpscout) | WARP 端点扫描思路与探测参数 | 见上游 |
| [amnezia-vpn/amneziawg-go](https://github.com/amnezia-vpn/amneziawg-go) | AmneziaWG 协议的 Go 实现 | MIT |
| [quic-go/quic-go](https://github.com/quic-go/quic-go) | MASQUE / HTTP-3 隧道 | MIT |
| [WireGuard LLC · wireguard-android](https://github.com/WireGuard/wireguard-android) | Android 端 `com.wireguard.android:tunnel`（VpnService + 用户态 wireguard-go） | Apache-2.0 |
| [makiuchi-d/gozxing](https://github.com/makiuchi-d/gozxing) | 从二维码截图导入配置 | BSD-2-Clause |
| [go-yaml/yaml](https://github.com/go-yaml/yaml) | 生成 mihomo 配置 | MIT / Apache-2.0 |
| [charmbracelet/bubbletea](https://github.com/charmbracelet/bubbletea) | 命令行模式（TUI） | MIT |
| [charmbracelet/lipgloss](https://github.com/charmbracelet/lipgloss) | TUI 样式 | MIT |
| [golang.org/x/crypto · net · sys](https://pkg.go.dev/golang.org/x) | 底层密码学、网络与系统调用 | BSD-3-Clause |
| [Jetpack Compose](https://developer.android.com/jetpack/compose) / [AndroidX](https://developer.android.com/jetpack) | Android 界面与生命周期 | Apache-2.0 |
| [Barlow](https://github.com/jpt/barlow) | 界面字体 | SIL OFL 1.1 |
| [JUnit](https://junit.org/) / [Robolectric](https://robolectric.org/) | 两端单测与无设备界面冒烟 | EPL-1.0 / MIT |

按「现状」提供，不对可用性、速度或适用性作任何承诺。
