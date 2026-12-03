# WINDGAP · 风隙 — Android

和桌面版共用一套设计语言（纸感 / 玄武双主题、松绿 + 陶土、4dp 切角卡片、Barlow 字体），
实现完全不同：桌面版是 Go + `lxn/walk` 的 GDI 自绘窗口，Android 版是 Kotlin + Jetpack Compose。

## 它做什么

一个最小的 Cloudflare WARP 客户端：

1. 首次连接时向 `api.cloudflareclient.com` 注册一台设备，拿到本机密钥对的对端公钥、地址段与账号 ID；
2. 用这些信息拼出标准 `wg-quick` 配置；
3. 交给官方 `com.wireguard.android:tunnel` 的 `GoBackend` 建立隧道（VpnService + 用户态 wireguard-go，无需 root）；
4. 连接后读 `cdn-cgi/trace` 显示出口 IP 与地区，并从后端取收发字节数。

## 与桌面版的差别

| | 桌面版 | Android 版 |
| --- | --- | --- |
| 隧道 | mihomo 内核（AWG / MASQUE / Psiphon / VPN Gate / 分流 / TUN） | WireGuard，WARP 官方口径 |
| 接入点 | 节点表，多协议 | 6 个 WARP 接入点 |
| 分流规则 | 支持 | 无，全局接管 |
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

产物在 `app/build/outputs/apk/{debug,release}/`。`release` 复用 debug 签名，方便侧载；
要上架请自行配置 keystore。

## 安装

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

首次点「连接」会依次请求通知权限与系统 VPN 授权，两者都同意后隧道才会建立。

## 结构

```
app/src/main/java/com/looomix/windgap/
├── MainActivity.kt          单 Activity，主题跟随设置
├── WindgapViewModel.kt      隧道状态机、注册、统计轮询、日志环形缓冲
├── core/
│   ├── Endpoints.kt         接入点表与格式化
│   ├── WarpAccount.kt       身份模型 + SharedPreferences 存储
│   ├── WarpRegistrar.kt     WARP 注册接口
│   ├── WgConfig.kt          wg-quick 文本生成
│   └── TunnelController.kt  GoBackend 封装
└── ui/
    ├── Theme.kt             双主题调色板与字体
    ├── Components.kt        卡片、八边形连接键、分段选择、标签栏
    ├── HomeScreen.kt        连接键 + 会话 + 流量 + 接入点
    ├── LogsScreen.kt        可筛选、可复制的运行日志
    ├── SettingsScreen.kt    接入点、外观、设备、关于
    └── WindgapApp.kt        品牌栏、标签栏、VPN 授权流程
```

## 测试

`app/src/test` 里两套纯 JVM 测试，不需要设备或模拟器：

- `CoreTest`：配置生成（地址族、全量路由、端点端口）、时长格式、字节单位、接入点回退。
- `ScreenSmokeTest`：在 Robolectric 真实窗口里把首页/日志/设置按手机尺寸组合一遍，
  捕捉编译器看不到的问题（资源缺失、主题读取、测量期异常）。

## 许可

GPL-3.0，与上游 `hezhanleiok/xehn` 一致。WireGuard 名称与 Android 隧道库版权归 WireGuard LLC。
