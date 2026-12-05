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
- 六种传输：WireGuard、AWG、GOOL（WARP-in-WARP）、MASQUE（HTTP/3）、MASQUE H2、MASQUE in MASQ；最后一项由桥内的双层 `connect-ip` 承载，不经过内核出站链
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

## 免责声明与合规提示

**请在安装、运行或分发本项目之前完整阅读本节。继续使用即视为已理解并接受以下全部内容。**

### 1. 按「现状」提供，不作任何担保

本软件及其源代码、二进制包、文档均按「现状」（AS IS）提供，不附带任何明示或默示的担保，包括但不限于对适销性、特定用途适用性、不侵权、可用性、连续性、速度、稳定性与数据完整性的担保。作者与贡献者不承诺软件无错误、不中断或能适配任何特定网络环境。详见 [LICENSE](LICENSE) 中 GPL-3.0 第 15、16 条。

### 2. 合法使用是使用者的唯一前提

本软件只在你自己的设备上配置一条加密隧道，本身不提供、不代理、不转售任何服务器或网络出口。是否可以使用、在何种场景下可以使用，取决于**你所在国家或地区**以及**你所在网络**的现行规定。

- 不同司法辖区对加密隧道、代理与 VPN 类工具的规定差异很大：有的允许个人自由使用，有的要求服务提供者在境内登记、取得许可或仅限企业自用，有的对提供、推广、经营相关服务设有明确禁止或刑事条款，也有国家对出入境、居留与雇佣场景中的相关使用另作审查。**本项目不构成任何法律意见，也不会替你判断合规性。**
- 如果你的所在地要求许可、备案或实名，请先完成相应手续再使用；如果所在地禁止此类工具，请不要安装或使用。
- 部分企业、学校与组织的网络使用政策同样限制此类工具，请遵守你所在组织的规则。

### 3. 禁止用途

无论所在地法律如何规定，均不得将本软件用于：侵入、扫描、干扰他人网络与设备；规避司法或行政机关依法实施的措施；传播违法或侵权内容；侵犯他人知识产权、隐私或其他合法权益；从事欺诈、赌博、洗钱等犯罪活动；以及其他违反适用法律的行为。上述行为与本项目无关，责任由实施者自行承担。

### 4. 第三方依赖与其可用性

WARP 出口由 Cloudflare 提供，其可用性、速度、覆盖区域与使用政策完全由 Cloudflare 决定，本项目无法保证，也无权代为承诺；Psiphon 出口、mihomo 内核及其它组件同样由其上游维护者决定生命周期。上游服务变更、限流、停止或封锁都可能导致本软件部分或全部功能失效，这不构成缺陷担保范围内的违约。

### 5. 出口管制与再出口

本项目包含加密功能。部分国家或地区对加密软件的出口、再出口、进口或使用实施管制或制裁限制。你应自行确认获取、携带、传输与使用本软件不违反适用于你的出口管制与制裁法规；不得将本软件提供给受制裁国家、地区、实体或个人。

### 6. 无数据收集，但日志由你掌握

本软件不上报遥测、不收集浏览记录，不向任何第三方服务器发送设备标识。配置、账号与运行日志仅保存在本机（桌面版为用户数据目录，安卓版为应用私有目录），卸载即删除。日志可能包含端点地址、出口 IP 与时间戳，向外分享前请自行评估隐私影响。

### 7. 名称、标识与第三方许可

「WINDGAP」「风隙」名称与图标归本项目所有；未经许可不得用于暗示背书、认证或官方发行。第三方组件遵循各自许可证，逐项见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)；本项目整体以 GPL-3.0 发布，分发二进制时须同时提供对应源代码与许可证全文。

### 8. 责任限制与赔偿

在适用法律允许的最大范围内，作者与贡献者不对因使用或无法使用本软件而产生的任何直接、间接、附带、特殊、惩罚性或后果性损失（包括数据丢失、业务中断、利润损失、法律后果）承担责任。若你违反上述条款或适用法律而引发第三方索赔，应由你自行承担并赔偿本项目维护者因此遭受的损失。

### 9. 条款变更

本免责声明可能随版本更新而调整，以仓库中最新版本为准；重大变更会在发布说明中提示。若你不同意变更后的条款，请停止使用并删除本软件。

### 10. 联系

合规问题、许可证问题或安全问题，请通过 [Issues](https://github.com/looomix/windgap/issues) 提出；涉及安全的漏洞请避免公开细节，先私下联系维护者。

> **English summary.** WINDGAP is provided "as is", without warranty of any kind. It only configures an encrypted tunnel on your own device; it does not provide, resell, or operate any server. You are solely responsible for complying with the laws of your country and the policies of your network. Do not use it for unauthorized access, to evade lawful measures, or for any illegal purpose. Some jurisdictions regulate or prohibit encrypted-tunnel/VPN tools, require licences for providers, or restrict the export of encryption software; nothing here is legal advice. Third-party exits (Cloudflare WARP, Psiphon) are outside this project's control. See the GPL-3.0 for the full warranty disclaimer and limitation of liability.

