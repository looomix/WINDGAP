# WINDGAP · 风隙

Cloudflare WARP 的 Windows 客户端：扫描可用端点、一键建立隧道，出口 IP／延迟／流量在一屏内看清。
界面层整体重做，扫描与隧道引擎沿用上游实现。

![浅色主题首页](docs/screenshots/home-light.png)

## 这是什么

WINDGAP 是 [hezhanleiok/xehn](https://github.com/hezhanleiok/xehn)（GPL-3.0）的二次开发版本。
原项目的扫描器、账号注册、mihomo 核心编排、分流与健康检查全部保留；**界面层（导航结构、配色、字体、控件形态、图标与品牌）重绘**，
不再使用原来的左侧栏 + 居中圆盘方案。

按 GPL-3.0 的要求，本项目继续以 GPL-3.0 发布，并保留上游作者的著作权署名，详见 [许可与致谢](#许可与致谢)。

## 界面变化

| | 上游 xehn | WINDGAP |
|---|---|---|
| 导航 | 左侧竖排栏 | 顶部横向标签栏，下划线指示当前页 |
| 首页结构 | 居中连接圆盘 + 下方三张信息卡 | 左侧「会话」控制台 + 右侧数据区，流量图独占整行 |
| 配色 | 蓝色玻璃拟态、极光渐变背景 | 纸感暖白／玄武黑，松绿主色 + 陶土辅色，无蓝色 |
| 字体 | 系统黑体单一字阶 | 内置 Barlow 承担标题与大号数字，中文仍用系统黑体 |
| 形态 | 大圆角、胶囊按钮、投影卡片 | 4px 切角卡片、1px 细描边、无投影、方形开关与方形连接键 |
| 设置页 | 单列纵向长滚动 | 两栏网格：连接与接管 / 分流规则，出口与启动 / 外观与诊断，宽窗口一屏读完 |
| 背景 | 波浪 + 极光渐变 | 平涂纸面 + 细点阵 + 一条斜向细线 |
| 图标 | 原有品牌图形 | 重新绘制的 WINDGAP 标记（切角方块 + 风线），由代码生成 |

![深色主题首页](docs/screenshots/home-dark.png)

## 功能

| 能力 | 状态 |
|---|---|
| WARP 端点扫描（两阶段探测 + 隧道验证） | 沿用上游 |
| 账号注册 / 轮换 | 沿用上游 |
| AmneziaWG / WireGuard / MASQUE / MASQUE-H2 隧道 | 沿用上游 |
| WARP-in-WARP 嵌套、Psiphon 出口、VPN Gate 出口 | 沿用上游 |
| 出口 IP / 延迟 / 国家显示，实时上下行曲线 | 沿用上游，重新排版 |
| 系统代理 / TUN 全局接管、分流预设与自定义域名 | 沿用上游 |
| 中英双语、浅色/深色/跟随系统 | 保留，开关移到顶栏 |
| 便携模式（配置、日志、账号都在 exe 同目录） | 沿用上游 |

## 快速开始

1. 到 [Releases](https://github.com/looomix/windgap/releases) 下载 `WINDGAP.x.y.z.zip`，解压到任意可写目录（不是只把 exe 拿出来）。
2. 双击 `WINDGAP\windgap.exe`，窗口打开后点左侧「连接」。
3. 首次连接会自动注册一个 WARP 账号并扫描端点。

发行包已内置 `core\mihomo.exe` 与 Geo 数据库，首次连接不需要另外下载。源码构建时程序会提示内核缺失，可用设置页「检查/下载内核」补齐。

## 构建

需要 Go 1.26+、Windows 10/11，以及 `rsrc`（把清单与图标编进 exe）：

```powershell
go install github.com/akavel/rsrc@latest
$env:GOPATH\bin\rsrc.exe -manifest app.manifest -ico logo.ico -o rsrc_windows_amd64.syso -arch amd64
go build -trimpath -ldflags "-s -w -H windowsgui -X main.version=1.0.0 -X main.windowsGUIBuild=1" -o windgap.exe .
```

打包成便携 ZIP（需要先准备 `core\mihomo.exe`）：

```powershell
.\pack.ps1 -Version 1.0.0
```

重新生成品牌图标（`assets/logo.png` 与 `logo.ico` 都由代码绘制，不依赖外部素材）：

```powershell
go run ./tools/mklogo -png assets/logo.png -ico logo.ico
```

## 自动构建

仓库带两套 GitHub Actions：

- `.github/workflows/ci.yml`：每次推送 `main` 或提交 PR，在 Windows runner 上跑 `go test ./...`、`go vet`、`go build`。
- `.github/workflows/release.yml`：推送 `v*` 标签（或手动触发并填版本号）时，下载 mihomo 内核与 Geo 数据库、打包 `WINDGAP.x.y.z.zip`、生成 `SHA256SUMS.txt`，并直接发布到 Releases。

发版就是打一个标签：

```powershell
git tag v1.0.0
git push origin v1.0.0
```

## 目录

```
windgap/
├── gui_theme_windows.go     配色、主题、圆角常量
├── gui_shell_windows.go     顶栏、页面外框、背景
├── gui_page_home2_windows.go 首页两栏布局与连接键
├── gui_fonts_windows.go     内置字体注册
├── gui_i18n_windows.go      中英文案表
├── gui_page_*.go            模式 / 设置 / 日志 / 关于
├── internal/core/           mihomo 编排（沿用上游）
├── tools/mklogo/            品牌图标生成器
└── docs/DESIGN.md           视觉规范：色板、字阶、间距、组件
```

## 许可与致谢

- 本项目以 **GPL-3.0** 发布，全文见 [LICENSE](LICENSE)。
- 上游：[hezhanleiok/xehn](https://github.com/hezhanleiok/xehn)，同样为 GPL-3.0；本仓库保留其全部著作权声明。
- 扫描引擎来自 [vernette/warpscout](https://github.com/vernette/warpscout)。
- GUI 基于 [lxn/walk](https://github.com/lxn/walk)（BSD-3-Clause，见 `third_party/walk/LICENSE`）。
- 内置字体 Barlow 采用 SIL Open Font License 1.1（`assets/fonts/`）。
- 运行时核心 mihomo 为 GPL-3.0，第三方声明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

程序只在你自己的设备上配置一条加密隧道，不提供也不代理任何服务器资源；按「现状」提供，不对可用性、速度或适用性作任何承诺。
