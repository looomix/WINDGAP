# WINDGAP 全项目体检与优化建议（v2 · 2026-12-05）

> 本轮对照 GitHub 近两年同类项目（usque、Oblivion、Aether、warp-plus、wgcf、warp.sh 等），
> 并核对 Cloudflare WARP 的注册 API、MASQUE 密钥与端点原理后，对桌面端 + Android 端做的第二次全面体检。
> 结论先给：**连接链路与协议实现已经站得住，本轮又定位并修掉一个会让「MASQUE in MASQUE」永远连不上的跨进程状态 bug；剩余差距主要在平台集成、可观测性与工程化，不在协议本身。**

---

## 一、Cloudflare WARP 原理核对（这是功能正确的依据）

| 要点 | Cloudflare 的真实规则 | 本项目现状 |
| --- | --- | --- |
| 注册 API | `POST /v0a4xxx/reg` 首注册必须先像 WireGuard（`key_type: curve25519` + `tunnel_type: wireguard`），再用 token `PATCH /reg/{id}` 换 ECDSA（`key_type: secp256r1` + `tunnel_type: masque`） | ✅ 两端一致实现 |
| 密钥类型 | WireGuard = `curve25519`（X25519）；MASQUE = `secp256r1`（ECDSA P-256） | ✅ 正确 |
| MASQUE 载体 | H3 = QUIC + extended CONNECT（`:protocol cf-connect-ip`）；H2 = TCP+TLS+mTLS 客户端证书 + `cf-connect-proto: cf-connect-ip` 的 CONNECT 流 + DATAGRAM capsule | ✅ 内核 `type: masque` / `network: h2` |
| 边缘 SNI | H3 用 `consumer-masque.cloudflareclient.com`；H2 用 `zt-masque.cloudflareclient.com`（前者不协商 h2） | ✅ 已分开写 |
| 边缘地址 | MASQUE 只服务 `162.159.198.1/.2`、`162.159.199.1/.2`（v4）；v6 只有 `2606:4700:103/104` 两块 | ✅ 常量与扫描池一致 |
| 边缘证书 | 端点 SNI 与地址永远不一致，因此正确做法是**固定边缘公钥**，不校验证书链 | ✅ `tlsConfig` pin 公钥 |
| 设备/端口 | 端口 `[2408,500,1701,4500]`（WireGuard）与 `[443,8443,...]`（MASQUE）来自注册响应 | ⚠️ 部分硬编码，可改为读注册响应 |

**结论**：没有发现「原理上就做不通」的项；之前「H2 连不上」的结论已被推翻（是 SNI 用错，不是协议不存在），H2 保留是正确的。

---

## 二、同类项目对照（近 2 年）

- **Diniboy1123/usque**：Go 重写 WARP MASQUE（RFC 9484 connect-ip），SOCKS5/HTTP 代理 + 原生 TUN。本项目桥的 `connect-ip` 与其同源，端点/SNI 数据也取自它。
- **bepass-org/oblivion**：Flutter GUI 的 WARP 客户端，MASQUE（quiche H3/H2）+ WireGuard（BoringTun），Android/Windows/Linux。可抄：**通知栏带流量与断开**、**按网络类型切 profile**。
- **CluvexStudio/Aether**：Rust，MASQUE H3/H2、嵌套 MASQUE（`--mim`）、嵌套 WireGuard（gool），**ClientHello 分片抗 DPI**、默认 BBR。
- **bepass-org/warp-plus**：Go，WARP + Psiphon + warp-in-warp，可抄 **psiphon 出口**（本项目桌面已有 Psiphon）。
- **ViRb3/wgcf**：非官方 CLI，注册/许可证/生成 WireGuard profile。可抄 **WARP+ license 绑定**与**注册 API 的 OpenAPI 契约**。

---

## 三、本轮体检结论（已修 / 已做）

1. **跨进程 nest 状态 bug（P0，已修）**：`Wgbridge` 是每进程独立的 Go 运行时，`masqueNestUp()/masqueNestError()` 在 `:core` 里算出来的结果，UI 进程读不到——所以 MASQUE in MASQUE 即使两层握手成功也永远显示「没有回应」。已新增 `core/NestState.kt`（文件通道，仿 `CoreState`），`:core` 轮询桥状态写入文件，UI 读文件。配套 `NestStateTest`。
2. **陈旧错误污染下一轮（P0，已修，1.5.3）**：`CoreState.error` 跨进程、跨启动存活，上一轮的报错会让 `awaitHandshake` 第一次轮询就判死并关掉刚起来的内核（日志里那句 `Mihomo shutting down` 的真相）。已按 `attemptSince` 隔离。
3. **MASQUE 出站 mipstack 崩溃（P1，已修，1.5.2）**：改为 `ip-stack: {mode: gvisor}`（映射写法，标量会被拒），宿主已验证 H3/H2 均 `warp=on`。
4. **内核日志落盘 + panic 兜底（P1，已修，1.5.2）**：进程被杀也留得下最后几十行，`Wgbridge.start()` 把 panic 转成错误。
5. **旧 MASQUE 密钥清理（P1，已修，1.5.2）**：1.5.0 及更早的 SEC1 缺曲线参数，永远连不上，升级后一次性丢弃重注册。

---

## 四、优化建议清单（≥20 条）

优先级 P0=能不能连上；P1=愿不愿天天用；P2=信任/工程/长期。

### P0 · 连接可靠性

**1. 注册失败逃生路：二维码 / 粘贴导入（Android）**
注册接口被墙时 App 就废了。桌面已有二维码导入，Android 目前只有文本导入。做法：设置页加扫码 + 从桌面版导出的账号 JSON 导入，写进同一个 `AccountStore`。

**2. 注册退避与限流保护**
连续失败时指数退避（1/2/4/8/16s），并避免同一 `install_id` 短时间反复 POST /reg——Cloudflare 会限流甚至短期拉黑设备指纹。

**3. 端点 × 端口并发竞速**
直连引擎目前是串行试路。做法：对 N 个端点并发握手，最先拿到回程流量的胜出，把首连时间从「最坏情况逐条超时」压到「一个 RTT」。

**4. 连接 watchdog / 僵尸内核检测**
内核 `running=true` 但 `ready()` 长时间无进展时，主动重启 `:core` 而不是无限等。可与现有 `awaitHandshake` 预算合并。

**5. 内核失败自动降级直连引擎**
内核模式（MASQUE/AWG/GOOL）全部失败时，自动回落到 WireGuard 直连并明确提示，而不是停在错误页。

### P1 · 功能完整度

**6. WARP+ 许可证绑定**
`PUT/POST /reg/{id}/account/license` 或 `PATCH /reg/{id}/account` 绑 `license` key，解锁 WARP+ 流量。可先做「粘贴 license key」最小闭环。

**7. 出口地区 / 数据中心选择（Android）**
桌面已有出口地区，Android 没有。注册响应与 `alternate_networks`（含 `tls_sockaddr`）可用来做「指定区域出口」。

**8. 通知栏快捷断开 / 重连**
现在通知只有一个「打开应用」的 intent。加「断开」action，把日常开关成本降到一次点击（Oblivion/Aether 都有）。

**9. 流量统计持久化 + 会话历史**
当前统计只读内核瞬时计数。把每次会话的上行/下行/时长落盘，首页给「本月用量 / 历史会话」。

**10. 端点与端口可配置 + 记住最优**
让用户手动加 `host:port`（已有部分），并持久化「上次成功组合」置顶；端口候选读注册响应而不是硬编码。

**11. 配置导入 / 导出（Android 增强）**
补「导出当前身份为二维码/JSON」，和桌面版互通，降低换机成本。

**12. 按网络类型 profile**
Wi-Fi 用一组设置、蜂窝用另一组（例如蜂窝强制走 GOOL、关闭 v6）。Oblivion/Aether 的成熟做法。

**13. 省电与后台保活**
引导用户把 App 加进电池优化白名单；检测长时间无流量时收窄 keepalive 或挂起空闲隧道。

**14. 更多语言**
桌面已有中英；可按 usque 的做法把 i18n 表扩到常见语种（成本主要在维护）。

### P2 · 安全与信任

**15. 密钥加密落盘（Android Keystore）**
`AccountStore`/`MasqueAccount` 的私钥目前是明文 JSON。用 Android Keystore 包一层 AES-GCM，或至少做 `MODE_PRIVATE` + 文件权限 0600 的兜底。

**16. 更严的边缘证书校验**
当前 pin 公钥是对的（SNI 与地址不一致）。可再加「公钥 SHA256 白名单」双保险，防中间人替换 peer key。

**17. DNS 泄露自检**
连上后跑一次 `whoami.cloudflare` / 本地解析对比，把「运营商解析 vs 隧道解析」的差异显式提示出来。

**18. 一键诊断导出**
把 core.log、last-config.yaml（已脱敏）、账号指纹、系统版本打包成可分享的报告（参考 Aether 的脱敏诊断）。

### P2 · 工程 / 性能

**19. Release 全自动 + 签名**
`android.yml` 已做 debug APK。补 release 签名（secrets）+ 自动上传 Release + 生成 SHA256SUMS，桌面 `release.yml` 同步。

**20. 关键状态机测试覆盖**
`runConnect`/`awaitHandshake`/`KernelBackend.ready` 是 bug 高发区，补 Robolectric 单测锁定「陈旧错误不能判死本轮」这类回归。

**21. QUIC 0-RTT / 会话恢复**
重连时复用会话票据，把二次连接从「完整握手」压到「半 RTT」，对移动网络切换尤其明显。

**22. 生产日志收敛**
`log-level` 已在 warning；再按构建类型（debug/release）关掉 Go 库日志与 `DrainLogs` 高频拷贝，省 CPU 与耗电。

**23. APK 体积与混淆**
已按 ABI 拆分（4 个包）。补 R8/resource shrink 减少 universal 包体积，并把 `app/libs/wgbridge.aar` 的构建产物继续留在 gitignore。

**24. 更新检查 + 同签名校验（Android）**
桌面已有 `update.go`。Android 补「检查 GitHub Release → 下载 → 校验 SHA256 与签名 → 提示安装」。

**25. 竞态与资源泄漏体检**
`go test -race`（桌面）、Kotlin 泄漏检测；重点看桥的 `pump`/`dropPeer` 与 `KernelVpnService` 的 descriptor 生命周期。

---

## 五、建议的落地顺序

1. **先做 1/2/4/5**（注册逃生 + watchdog + 降级）——决定「连不上时能不能自救」。
2. **再做 8/9/10/18**（通知开关、用量、记住最优、诊断导出）——决定「愿不愿天天用」。
3. **最后 15/19/24/25**（密钥加密、自动发布、更新、race 体检）——决定「敢不敢长期用、能不能放心分发」。

本轮已落地的是 **跨进程 nest 状态**（问题 1 的同类根因）与 **陈旧错误隔离**，其余按上表顺序继续推进即可。
