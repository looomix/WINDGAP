# WINDGAP · 风隙 — Android

和桌面版共用一套设计语言（纸感 / 玄武双主题、松绿 + 陶土、4dp 切角卡片、Barlow 字体），
实现完全不同：桌面版是 Go + `lxn/walk` 的 GDI 自绘窗口，Android 版是 Kotlin + Jetpack Compose。

## 它做什么

一个最小的 Cloudflare WARP 客户端：

1. 首次连接时向 `api.cloudflareclient.com` 注册一台设备，拿到对端公钥、地址段与账号 ID；
2. 用这些信息拼出标准 `wg-quick` 配置；
3. 交给官方 `com.wireguard.android:tunnel` 的 `GoBackend` 建立隧道（VpnService + 用户态 wireguard-go，无需 root）；
4. 连接后读 `cdn-cgi/trace` 显示出口 IP 与地区，并从后端取收发字节数。

连接不是「点一下就完事」：它会按「先扫默认端口、再换端口」的顺序试若干条路径，
每条路径都要拿到一次真实握手才算成功（接口 UP 但对面不回包的情况并不少见）。

## 连不上的时候

- **自动换路**：默认先试 2408，再试 500 / 1701 / 4500；接入点从选中的那个扩散到其他 anycast 地址。
  上一次成功的组合会被记住并优先使用。
- **重试有进度**：状态行显示「第 3/10 次 · 162.159.192.1:500」，不是无声卡住。
- **换身份**：多台设备身份会保存在本地，一条路径全挂时自动换一个再试，不必重新注册。
- **导入身份**：设置 →「导入配置」，粘贴 `wg-quick` 文本或导出的 JSON。
  注册接口被墙、但你在桌面版注册过，就把身份搬进来用。
- **切网重建**：Wi-Fi 与蜂窝切换后自动重建隧道，会话计时不清零。
- **固定对端公钥**：注册响应里的服务端公钥必须等于 WARP 的，否则直接中止，避免被引导到第三方。

## 与桌面版的差别

| | 桌面版 | Android 版 |
| --- | --- | --- |
| 隧道 | mihomo 内核（AWG / MASQUE / Psiphon / VPN Gate / 分流 / TUN） | WireGuard，WARP 官方口径 |
| 接入点 | 节点表，多协议 | 6 个 WARP 接入点 |
| 分流规则 | 支持 | 无，全局接管 |
| 多身份 | 账号轮换 | 多身份保存，失败自动切换 |
| 界面 | walk 自绘 + GDI | Compose |

Android 版没有协议矩阵和分流规则：那部分依赖 mihomo 内核，需要 gomobile + NDK 打包。
这一版刻意只做 WARP 这一条闭环，保持工程可读、可维护。

## 构建

前置：JDK 17、Android SDK（platform 35、build-tools 35.0.0）、Gradle 8.9。
仓库不提交 wrapper 的 jar，直接用系统 Gradle：

```bash
cd android
echo "sdk.dir=/path/to/android-sdk" > local.properties
gradle :app:assembleDebug        # 或 :app:assembleRelease
gradle :app:testDebugUnitTest    # 纯 JVM 测试，不需要设备
```

产物在 `app/build/outputs/apk/{debug,release}/`，按 ABI 拆成 `arm64-v8a` / `armeabi-v7a` / `x86_64`
和一个 `universal`。`release` 复用 debug 签名，方便侧载；要上架请自行配置 keystore。

## 安装

```bash
adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk   # 按手机 ABI 选，或装 universal
```

首次点「连接」会依次请求通知权限与系统 VPN 授权，两者都同意后隧道才会建立。

## 结构

```
app/src/main/java/com/looomix/windgap/
├── MainActivity.kt          单 Activity，主题跟随设置
├── WindgapViewModel.kt      隧道状态机、注册、统计轮询、日志环形缓冲
├── core/
│   ├── Endpoints.kt         接入点表与端口候选
│   ├── Paths.kt             探测顺序：先扫默认端口再换端口
│   ├── WarpAccount.kt       身份模型 + 多身份存储
│   ├── ConfigImport.kt      wg-quick / JSON 导入
│   ├── WarpRegistrar.kt     WARP 注册接口（对端公钥固定）
│   ├── WgConfig.kt          wg-quick 文本生成与脱敏
│   └── TunnelController.kt  GoBackend 封装 + 握手探测
└── ui/
    ├── Theme.kt             双主题调色板与字体
    ├── Components.kt        卡片、八边形连接键、分段选择、标签栏
    ├── HomeScreen.kt        连接键 + 会话 + 流量 + 接入点
    ├── LogsScreen.kt        可筛选、可复制的运行日志
    ├── SettingsScreen.kt    接入点、外观、设备、关于
    └── WindgapApp.kt        品牌栏、标签栏、VPN 授权流程
```

## 测试

`app/src/test` 里四套纯 JVM 测试，不需要设备或模拟器：

- `CoreTest`：配置生成（地址族、全量路由、端口、脱敏）、时长格式、字节单位、接入点回退。
- `WarpRegistrarTest`：注册响应的扁平/带壳/错误三种形状、对端公钥不匹配时拒绝、配置能被后端解析。
- `ImportAndPathsTest`：wg-quick 与 JSON 导入、IPv6/DNS 主机名解析、探测顺序与预算。
- `ScreenSmokeTest`：在 Robolectric 真实窗口里把首页/日志/设置按手机尺寸组合一遍，
  捕捉编译器看不到的问题（资源缺失、主题读取、测量期异常）。

## 许可

GPL-3.0，与上游 `hezhanleiok/xehn` 一致。WireGuard 名称与 Android 隧道库版权归 WireGuard LLC。
