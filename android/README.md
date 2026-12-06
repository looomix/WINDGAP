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
- **测速选路**：设置页可对 6 个接入点做 TCP 往返计时，一键切到最快的那条；延迟在接入点行内显示。
- **手动指定**：填 `host:port`（支持域名、IPv4、`[IPv6]:port`），端口写死时优先走这条路径。

## 与桌面版的差别

| | 桌面版 | Android 版 |
| --- | --- | --- |
| 隧道 | mihomo 内核（AWG / MASQUE / Psiphon / VPN Gate / 分流 / TUN） | 两套引擎：WARP 直连（WireGuard 库）／内核模式（内置 mihomo） |
| 接入点 | 节点表，六种传输 | 6 个 WARP 接入点；六种传输全部可选（MASQUE 系走内核，套娃走桥） |
| 分流规则 | 支持 | 内核模式支持（全局 / 绕过大陆，私有网段始终直连） |
| 按应用分流 | 支持 | 支持（`VpnService` 白/黑名单，内核模式生效） |
| 测速选路 | 支持 | 支持，设置页一键选最快 |
| 手动接入点 | 支持 | 支持，`host:port` |
| 多身份 | 账号轮换 | 多身份保存，失败自动切换 |
| 关于页 | 版本、内核、许可、更新检查、远程控制、项目链接、免责声明 | 同样的卡片，去掉远程控制（安卓端没有控制服务可对接） |
| 界面 | walk 自绘 + GDI | Compose |

WARP 直连引擎只走一条闭环：轻、省电、默认。内核模式把 mihomo 用 gomobile 编译进 `app/libs/wgbridge.aar`，
由 `KernelVpnService` 建 TUN 并把描述符交给内核，因此分流规则、fake-ip DNS 与协议矩阵由同一份配置驱动。
内核模式可以工作，但还没有在真机上做过长时间稳定性验证，出问题时切回 WARP 直连即可。

### 内核模式的三个修正（1.4.0）

1. **「已连接」不再等于「有出口」**。旧版本只问内核的 `/version`，内核活着就算连上；
   现在连接判定是让内核自己带着请求从选中的出口出去（`/proxies/PROXY/delay`），
   拿不到延迟就不算成功，失败原因直接显示出来。
2. **多端口交给内核做**。四个 WARP 端口各建一个 outbound，放进一个 `url-test` 组，
   由内核在真正发流量时完成握手挑选；客户端不再为每个端口重建一次 TUN（那正是按钮反复跳的来源）。
3. **内核跑在独立进程**（`:core`）。mihomo 是 Go 运行时，配置被拒或栈内 panic 会结束整个进程；
   放进子进程后，UI 只会看到「内核进程被回收」，不会跟着闪退。状态通过 `CoreState` 文件与
   controller 端口跨进程读取。

出口 IP 在两张引擎下都是真实值：内核模式经内核的混合端口（`127.0.0.1:7890` 或自定义）
发起多源探测，直连模式因为应用本身在隧道内，直接请求即可。

### 1.6.7：套娃外层握手加重试，桥日志不再丢失

- 套娃（MASQUE in MASQUE）走 `startMasqueNestLayers` 时从不调用内核的日志订阅
  `capture()`，导致桥自身的 `logf` 既不进 `core.log` 也不进内存缓冲——外层/内层握手
  的真实错误（`outer quic: …`、`inner quic: …`）全部消失，UI 只能给一句笼统的
  「外层或内层握手失败」。现 `StartMasqueNest` 先行 `capture()`（幂等，与内核路径
  共用同一订阅），错误细节落到 `core.log`，便于定位真实断点。
- 外层 QUIC 是唯一「脚下还没有隧道」的握手，原来只单发一次、20 秒超时，移动链路丢一个
  Initial 就让整条套娃失败；内层反而有重试。现外层也换新 socket 重试 2 次，行为与内层
  对齐。两条修复都不改变已建立的隧道数据面。

### 1.6.6：内核日志摘要不再被截断，套娃出口探针加重试

- 内核模式启动时，安卓侧会先把一行 `config: transport=… outbounds=…` 摘要写进 `core.log`，
  Go 核心随后重开日志文件时原先用 `O_TRUNC`，把这行摘要整体截掉；重连时句柄还停在旧偏移，
  导致新一轮日志尾部落在新 EOF 之后。现改为 `O_APPEND`：摘要行保留，追加写都落在当前 EOF。
- 套娃（MASQUE in MASQUE）内层 whoami DNS 探针原先只单发一次、等 8 秒，移动链路丢一个包就
  永久留空出口。现外层重试 3 次，每次 4 秒子超时，每次换独立随机 DNS 标识与源端口；父上下文
  预算放宽到 14 秒。探针仍为尽力而为：失败不判隧道失败，仅出口留空。

### 1.6.5：内核出口探测源对齐桌面与参考端，去掉无效探测目标

内核传输（AWG/GOOL/MASQUE/MASQUE H2）的出口探测链重写为桌面端与参考 APK 验证过的
顺序：先打 `speed.cloudflare.com/meta`（带 `Referer`，一次 JSON 同时取回出口 IP 与地区码，
不带 Referer 该端点会 403），再走明文 HTTP 的 `ip-api.com`（免 TLS 握手，回暖中的出站更快）、
裸 IP 的 `api.ipify.org`，最后才回退 Cloudflare `cdn-cgi/trace`。非 Cloudflare 回声前置，
避免出口能出但到不了 cloudflare.com 时把预算全耗在被限的 trace 上。原先首探测目标
`https://1.1.1.1/cdn-cgi/trace` 实际不提供 trace（空体/连接失败），已移除；探测失败的
真实原因（HTTP 状态码 / 异常类型）仍写进连接日志，便于区分端口未监听、端点被限与 DNS 受限。

### 1.6.4：六种传输都回传出口 IP，内核 DNS 与探测源对齐桌面

内核传输（AWG/GOOL/MASQUE/MASQUE H2）在部分运营商网络下取出口地址会
误报「取不到」：核心 DNS 直连被阻断时，按域名解析探测目标会超时。配置补上
`respect-rules` 与 `proxy-server-nameserver`，代理边缘直连解析、其余名称走
隧道规则；探测源先打 Cloudflare 解析器 IP 字面量（不经过 DNS），再回退域名
trace 与明文 HTTP 的 ipify，并把真正的失败原因写进连接日志。

套娃（MASQUE in MASQUE）此前刻意隐藏出口。现在内层隧道起来后，桥通过内层
发一条 DNS whoami 查询（`whoami.cloudflare.net` TXT），从应答里取回第二跳
的 `remote_ip` 与 `country_code`，经状态文件回传 UI；内层收包由单一后台读取
者统一分发，回声、出口探针与 TUN 转发不再争抢同一个 QUIC 数据报。

### 1.6.3：出口探测多源兜底，内核握手等待按墙上时间放宽

内核隧道的数据面已经由就绪探针证明可用，但取出口地址只打 Cloudflare trace
一个源；该源在部分移动网络下被限、瞬时 403 或偏慢时，就会误报「出口信息暂时
取不到」，AWG/GOOL 首把连接尤其容易踩到。现在 trace 取不到就回退到
`api.ipify.org` 取裸出口 IP（不带地区码），与桌面端的多源探测对齐。

另外就绪判定原来按轮次计数，而 `ready()` 内部的延迟探测一次最长阻塞 5 秒，
25 秒预算被实际墙上时间漂移拉长；改为按 elapsed time 判超时，内核握手等待
放宽到 60 秒，覆盖 GOOL 双层链与 AWG 伪装包在弱移动网络下的慢握手，不再
在握手完成前被误杀。

### 1.6.2：会话「隧道」名称跟随实际传输

内核引擎可以承载六种传输里的任意一种，但「本次会话」的「隧道」栏一直写死成
`WireGuard · 多端口`，于是 AWG/GOOL/MASQUE/MASQUE H2 都显示成 WireGuard，套娃也
显示成「WireGuard · 多端口 · 双层隧道」。现在连接时按实际选中的传输取名，套娃显示为
「MASQUE in MASQ · 双层隧道」。

### 1.6.1：套娃（MASQUE-in-MASQUE）真机稳定性与出口显示

内层 QUIC 握手要走外层隧道，移动网络下超过 quic-go 默认 5 秒无进展就会被判 idle 超时，
表现为间歇性 `inner quic: timeout: no recent network activity`。现在把握手空闲窗口放宽到
20 秒，内层握手改用独立预算并在失败时重试一次，外层已建立时内层重试成本很低。同时修正
套娃模式下首页出口位一直停在「正在确认出口」的问题，改为明确显示「双层隧道 · 不显示出口」。

### 1.6.0：端点与端口改读注册响应，不再硬编码

注册响应的 `config.peers[0].endpoint` 本来就带着这台设备该用的 anycast 地址（`v4`/`v6`/`host`）
和端口表（`ports`）。之前入口和端口是写死的（`162.159.192.1`、`[2408,500,1701,4500]`）；
现在注册时把它们读进 `WarpAccount`/`MasqueAccount`，连接时优先用注册响应给的值，
老账号或响应缺字段时回落到内置值。这样 Cloudflare 改边缘地址/端口时两端会自动跟上，
不需要改代码重发。桌面端同步做了同一件事（`register.go`/`masque.go`）。

### 1.5.5：出口 IP 不再泄漏成运营商地址

内核引擎把本应用排除在隧道外，所以「直连取 cdn-cgi/trace」拿到的永远是手机自己的运营商
IPv6（240e:…），不是隧道出口——之前 `fetchExit()` 在代理探测失败时回落到直连，AWG 和
MASQUE in MASQ 就都显示成了运营商地址。现在内核引擎一律不走直连回落，套娃模式干脆不显示
出口 IP（它没有混合端口可跑 trace），改为「双层隧道已建立」。

### 1.5.4：套娃状态跨了进程，UI 永远看不到「已连通」

MASQUE in MASQUE 的桥跑在 `:core` 进程里，而 `Wgbridge` 是每进程独立的 Go 运行时——
服务进程算出来的 `masqueNestUp()`，UI 进程自己的那份桥永远读不到，所以即使两层握手成功，
界面也只会等到超时然后报「没有回应」。修复：`:core` 把桥的状态轮询写进 `nest-state.properties`
（和 `CoreState` 同一条文件通道），UI 进程改读这个文件；配套 `NestStateTest` 锁定四态往返。

### 1.5.3：真正的原因——上一轮的报错把这一轮判死

真机日志把 1.5.2 的猜测全推翻了：内核启动、构建代理、收到握手响应，然后同一秒里被我们自己关掉。
`CoreState` 是和 `:core` 进程共享的状态文件，跨进程、跨启动都活着；上一轮（甚至上一次开应用）留下的
`error` 字段会被这一轮的 `failureReason()` 立刻读到，`awaitHandshake` 于是第一次 400ms 轮询就判定失败，
随后 `down()` 把刚起来的内核关掉——日志里那句 `Mihomo shutting down` 就是这么来的。
AWG / GOOL 也倒在同一个地方，不是它们自己连不上。

现在按「本轮开始时间」过滤：`KernelBackend.up()` 记下 `attemptSince`，只有 `since >= attemptSince`
的快照才算这一轮的结果；`:core` 每次 `onCreate` 只清 `running`、不再写「被系统回收」这条假错误，
`startEngine` 在内核启动前先认领状态文件。MASQUE H3 / H2 与 AWG / GOOL 都应该能走到真正的握手判定。

### 1.5.2：内核一启动就死，套娃 26 秒超时

1. **MASQUE 出站换了用户态栈**。mihomo 的 masque 默认用 mips（`metacubex/mipstack`），真机上内核启动约一秒后
   进程就消失，UI 只能读到「内核进程被系统回收」——原因跟着进程一起没了：Go 侧日志只存在内存环形缓冲里。
   现在 masque 出站显式写 `ip-stack: {mode: gvisor}`（必须是映射写法，标量不会被 `IPStackOption` 接受；
   gVisor 本来就是 TUN 在用的栈，编译时已带 `with_gvisor`）。宿主机用同一份配置验过 h3 与 h2 都能拿到 `warp=on`。
2. **内核日志落盘**。桥把 mihomo 的每一行日志同步写到 `files/core.log`，进程被杀也留得下最后几十行；
   `Wgbridge.start()` 外面包了 `recover`，解析阶段的 panic 转成正常错误返回并写明原因，UI 不再只看到「被回收」。
3. **套娃等满 60 秒**。真机上 MASQUE in MASQUE 在 25 秒被判死，两层 QUIC 握手在移动网络上根本来不及。
   现在桥会依次打 `dialing outer` / `both layers established, probing` / `up (echo answered)`，
   套娃模式失败也不再套用「内核已启动但没有一条线路完成握手」的说法。
4. **旧密钥一次性清理**。1.5.0 及更早注册的 MASQUE 设备用的就是那份缺少曲线参数的密钥，永远连不上；
   升级后首次启动按 `masque_key_format` 丢弃一次，下次连接自动重新注册。

### 1.5.1：真机上的两个硬故障

1. **`failed to parse private key: x509: unknown elliptic curve`**。这不是 H2 的问题，所有 MASQUE 传输都挂在同一步。
   Android 的 Conscrypt 在 PKCS#8 里给出 EC 私钥时，内层 `ECPrivateKey` **省略了 `[0] parameters`**——
   曲线名只写在上一层的 AlgorithmIdentifier 里。Go 的 `x509.ParseECPrivateKey` 只看内层，
   拿不到曲线就报 unknown curve。以前那版「跳过 PKCS#8 外壳」的做法把这段原样搬了过去。
   现在改成自己重建 SEC1：取出 32 字节标量，显式写入 `prime256v1` 的 OID，输出固定 51 字节。
   验证分两步：JVM 单测断言标量与 `ECPrivateKey.getS()` 一致、OID 字节正确；
   同一份输出交给 Go 的 `x509.ParseECPrivateKey`，返回 `curve: P-256 match: true`。
2. **切换传输协议后，内核仍按旧配置启动**。`:core` 与 UI 是两个进程，`SharedPreferences` 各存一份缓存，
   服务里读到的永远是它第一次启动时那份（日志里表现为切到 MASQUE / GOOL / AWG 都还在启 `transport=masque-h2`）。
   现在 UI 进程在启动服务前把账号与全部选项写成 `core-request.json`，服务只读这份快照，
   不再依赖跨进程的偏好缓存。

### 1.5.0：MASQUE H2 真的通了，六项全部可用

上一版把 H2 判成「Cloudflare 边缘不提供 h2」，结论错了——错的不是协议，是 **SNI**。
HTTP/2 监听器不住在 consumer 那套凭证后面，它认的是零信任那一个：

```text
openssl s_client -connect 162.159.198.2:443 \
  -servername zt-masque.cloudflareclient.com -alpn h2
→ ALPN protocol: h2
```

换这个 SNI 之后，mihomo 的 `network: h2` 出站用真 WARP 设备连上去，`cdn-cgi/trace` 连续三次
返回 `ip=104.28.208.150 warp=on`。8443 也是同一个监听器，所以候选边扩成
「4 个地址 × 443/8443」，仍然交给 url-test 选活的。这条线索来自你给的 Warp-Masque 仓库
（`sni_candidates` 里有 `zt-masque.cloudflareclient.com`），它的 `h2_ports` 也印证了 443 之外还有 8443。

同时做了一轮代码体检：

- 删掉未使用的 `Transport` 数据类与 `SectionLabel` 组件；
- `KernelBackend` 在套娃模式下不再去问内核控制器（`ready` / `exitInfo` / `statistics`），
  失败原因也只在套娃模式下读桥的错误，避免上一次套娃的报错把后来的 WireGuard 连接直接判死；
- H2 的测试补上三条硬断言：SNI 必须是零信任那个、必须同时扫 443 与 8443、不许出现 `network: h3`。

### 1.4.9：MASQUE in MASQUE 真正落地

协议下拉里的第六项「MASQUE in MASQ」不再写「开发中」。它是唯一一条绕过内核的传输：
mihomo 的 masque 出站可以把业务流量塞进隧道，却没法把自己那条 QUIC 握手再塞进另一个 masque
（直接 `dialer-proxy` 链和 socks 中继两条路都在 20 秒后超时，内层流以 `H3_NO_ERROR` 收尾）。
所以这条路直接落在桥里（`bridge/nest.go`）：

1. 外层：普通 UDP 拨 162.159.198.2:443，`connect-ip` 拿到第一条 L3 隧道；
2. 中间：把这条隧道包装成一个 `net.PacketConn`，自己组 IPv4/UDP 报文（源地址是外层设备拿到的
   172.16.0.2，UDP 校验和按 IPv4 允许的方式留零）；
3. 内层：第二个 WARP 设备的 QUIC 握手就走这个 PacketConn，再 `connect-ip` 出第二条隧道；
4. 数据面：内层隧道的原始 IP 包与 `VpnService` 的 fd 双向对拷——WARP 本身就是 L3 隧道，
   边缘负责路由，不需要再套一层用户态 TCP/IP 栈。

判据不是「握手成功」，而是**穿过去有回应**：宿主探针（`cmd/nestprobe`）在两层都建立后发一个
ICMP echo 到 1.1.1.1，只有收到回包才算通过。真账号实测返回
`ok: both layers up, ICMP echo answered`。

真机上第一次选它会自动注册两台独立设备（外层 + 内层，各自一把 ECDSA 密钥），分别存
`masque_device` 与 `masque_inner_device`；接口地址用内层设备被分配到的那个，MTU 1280。

### 1.4.8：MASQUE H2 可选

- 协议下拉里新增「MASQUE H2」：C ONNECT-IP 走 HTTP/2，而不是 QUIC。Cloudflare 的 h3 与 h2
  不在同一组 anycast 地址上，所以配置里一次写六个候选边（162.159.198.1/.2、199.1/.2、195.1、192.1），
  由 url-test 选活的那个；一个都不活时失败信息里带 TLS 那一行，不再只是“没握手”。
- 参考实现（Xehn）里 h2 与 nest 都走 `connect-ip-go` 自己的 netstack 路径（二进制里能看到
  `masqueH2PoolsV4`、`masqueNest`、`connect-ip-go` 的 client_h2.go），不是靠 mihomo 的出站链，
  所以我们的 h2 只能用 mihomo 的 `network: h2` 这条路来对。

### 1.4.7：MASQUE 注册 401

第一次 `POST /reg` 里带的是本机已有的 WireGuard 公钥，而 Cloudflare 对已经挂在设备上的密钥回 `1001 Invalid public key`
——同一把钥匙不能开两张 enrolment。改成每次都用一把全新的临时 curve25519 公钥（只为满足形状检查，之后不再使用），
并在收到 1001 时换一把重试一次。

### 1.4.6：真机反馈修复

- **MASQUE 注册失败（PKCS#8 缺少算法标识）**：把 PKCS#8 拆成 SEC1 时只跳过了长度字节、没跳过内容，
  于是在真机上永远落在算法标识中间。改成按字段整段跳过，并用 JVM 真实生成的 P-256 私钥做单测，
  连续 20 次都通过。
- **传输协议挪到首页**：一行下拉，选完就定了引擎——WireGuard 走直连库里那套，其余三项走内核。
  设置页里那一整块矩阵删掉了。
- **失败后不能切直连**：以前 `setEngine` 只允许在「已断开」时切换，而失败后状态是「异常」，
  于是只能杀进程。现在异常态也算停机态，并且失败收尾会先 `down()` 掉接口。
- **日志太少**：内核启动时会写一份脱敏后的 `last-config.yaml`（私钥只留前缀），并把配置摘要
  （传输、出站数、DNS、分流）写进 `core.log`；启动后按 1.2s / 3s / 6s 抓三轮内核日志，
  不再只抓一次。日志页新增「拉取内核日志」，把 `core.log` 的尾部带进应用日志。
- **DNS 与出口**：新增设置卡片，自定义解析器、是否向应用下发 DNS、是否拦截隧道内 :53。

### 1.4.5：GOOL 与 MASQUE

- **GOOL（WARP-in-WARP）**：两个已注册设备用 `dialer-proxy` 串起来，内层握手从外层出口发出。
  首次选择 GOOL 会自动注册第二个身份并单独存放——轮换可见身份不会悄悄改掉这条链。
  验证：Linux 上用两个真 WARP 设备跑同一条链，出口 IP 与单跳不同、`cdn-cgi/trace` 返回 `warp=on`。
- **MASQUE**：这一次真正落地了，而且不是移植——mihomo 自带 `masque` 出站，服务端就是
  `consumer-masque.cloudflareclient.com`。卡点从来不是平台，而是**凭证形态**：WireGuard 身份是
  curve25519 密钥，MASQUE 要 ECDSA P-256 客户端证书。所以改用两步注册：先用普通 WireGuard 形状的
  设备换一个 id/token，再用 `PATCH /reg/{id}` 把设备切成 `tunnel_type: masque` 并换上 EC 公钥。
  客户端私钥 `Key.getEncoded()` 出来是 PKCS#8，而内核只吃 SEC1，所以注册时把外层 SEQUENCE 拆掉，
  只存 SEC1；边缘公钥是 PEM，也在这里转成 DER。
  验证：真 WARP MASQUE 设备 + 真 mihomo，`curl` 取 `cdn-cgi/trace` 返回 `warp=on`（ip `104.28.208.150`）。
- **仍然开发中**：MASQUE H2（Cloudflare 的 HTTP/2 监听器从本机网络握手被重置，没有可用组合，
  不点亮）、MASQUE-in-MASQUE（mihomo 的 masque 出站不支持把 QUIC 拨号再套进另一个 masque，
  需要把桌面 `nest.go` 那套 netstack 套娃搬进桥）。前者已在 1.4.8 给出可选入口，
  后者已在 1.4.9 用桥内双层 `connect-ip` 实现。

### 1.4.4：按应用分流与 AWG（协议矩阵第 2 项）

- **按应用分流**（设置 → 按应用分流）：全部应用 / 仅选中的应用 / 除选中的应用，配一个可搜索的
  应用选择器。分流由系统 VPN 接口在进隧道前完成（`addAllowedApplication` / `addDisallowedApplication`），
  和内核里的域名规则互不影响；本应用自身始终被排除在隧道外，否则内核自己的 WARP 套接字会绕回自己。
  需要 `QUERY_ALL_PACKAGES` 权限，否则 Android 11+ 会把第三方应用从列表里藏起来。
- **AWG（AmneziaWG）**：内核模式的传输协议可选 WireGuard 或 AWG，走 mihomo 自带的 `amnezia-wg-option`，
  不需要第二套引擎。参数不是随便写的：`version: 3` + `s1..s4 = 0` + `h1..h4 = 1..4` 让握手与数据帧
  与普通 WireGuard 逐字节一致，只在前面多塞 `jc` 个 `jmin..jmax` 字节的垃圾包——这是唯一对真实
  WARP 边缘成立的组合（用库里默认的握手类型，边缘根本不回响应），所以固定成常量，只有垃圾包大小随机。
- 校验方式：在 Linux 上用真实注册的 WARP 账号跑同一份配置，经内核混合端口 `curl` 取
  `cdn-cgi/trace`，WireGuard 与 AWG 都返回 `warp=on`；`jmax` 每次连接随机，握手仍然成功。

### 1.4.3：TUN 被 packages.xml 权限拒绝打断

1.4.2 修掉 gVisor 缺失后，下一处 TUN 启动错误被日志直接暴露出来：

```
内核 TUN 未启动：build android rules: read packages list: open /data/system/packages.xml: permission denied
```

原因：不带 `cmfa` 标签编译时，mihomo 会启动它内部的安卓包管理器，直接读
`/data/system/packages.xml`；普通第三方应用没有这个文件的权限，TUN 随之中止。
包名分流规则本应用并不使用，因此桥改用 `-tags "with_gvisor,cmfa"` 编译，跳过这个内部扫描器
（与 CMFA 在安卓上的嵌入方式一致）。校验：新 `libgojni.so` 中 `packages.xml` 引用为 0。

### 1.4.2：内核模式「已连通但无网络」

1.4.1 的内核模式只有探测流量能过，App 自身流量全被丢进黑洞。原因不在配置也不在 WARP 账号：
mihomo 的 TUN 栈指定为 gVisor，而打包进 App 的 `wgbridge.aar` 编译时没带 `-tags with_gvisor`，
gVisor 根本没有被编进库里。mihomo 遇到这种情况只打一行
`Start TUN listening error: gVisor is not included in this build`，然后照常开着代理端口继续跑，
`hub.Parse` 返回成功——于是 App 显示「已连通」、出口 IP 和延迟都正常，但没有一个包进入隧道。

- 桥改用 `gomobile bind -tags with_gvisor` 重新编译；`libgojni.so` 里 gVisor 符号从 6 条（只剩错误文案）增加到 1.5 万条。
- 桥新增 `DrainLogs()`：`KernelVpnService` 在 `start()` 后 1.5 秒回读内核日志，把 `core.log` 落盘，
  一旦出现 `Start TUN listening error` 就以「内核 TUN 未启动：<原因>」停下并把原因显示在首页，
  不再让一个死掉的 TUN 冒充连接成功。
- `dns-hijack` 补上 `tcp://any:53`，解析器 UDP 超时改走 TCP 时不会漏掉劫持。
- 协议矩阵里 AWG / GOOL / MASQUE 系不再写「桌面版专有」，改为「开发中」：这些协议在 Android 上能实现
  （参考实现就是把 mihomo、amneziawg-go 与 MASQUE 引擎一起用 gomobile 编进 so），
  只是要把对应的 Go 引擎移植进桥，不是平台限制。
- `CoreBuildTagTest` 守住这条线：`bridge/README.md` 与 CI 里缺 `-tags with_gvisor` 就红。

### 1.4.1：关于页与统一标识

- 新增「关于」页：本程序（版本 / 构建 / 内核 mihomo 版本 / 内核许可 / 协议引擎 / 设备 ABI）、
  客户端更新（查 GitHub 最新 Release，比对当前版本）、项目链接（主页、发布页、反馈、第三方声明、GPL 全文、内核来源）、
  开源与许可说明、免责声明、复制诊断。
  `KERNEL_VERSION` 是常量，`KernelVersionTest` 会读 `bridge/go.mod` 校验，避免关于页显示的版本与实际内核脱节。
- 标识统一：`tools/mklogo` 现在同时产出 `assets/logo.png`、`logo.ico` 与
  `res/mipmap-*/ic_launcher{,_round,_foreground}.png`，界面里的 `BrandMark` 用同一套几何重绘
  （切角位置 0.78/0.18、0.90/0.34，圆角 0.10，笔画 0.105 圆头）。
  旧的八边形图标、三斜杠矢量、`mipmap-anydpi` 冗余定义全部删除，避免不同启动器取到不同图标。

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
├── BootReceiver.kt          开机自启（仅内核引擎）
├── core/
│   ├── Endpoints.kt         接入点表与端口候选
│   ├── Paths.kt             探测顺序：先扫默认端口再换端口
│   ├── WarpAccount.kt       身份模型 + 多身份存储
│   ├── ConfigImport.kt      wg-quick / JSON 导入
│   ├── WarpRegistrar.kt     WARP 注册接口（对端公钥固定）
│   ├── WgConfig.kt          wg-quick 文本生成与脱敏
│   ├── TunnelController.kt  GoBackend 封装 + 握手探测
│   ├── TunnelBackend.kt     引擎抽象：ready / latency / exitInfo / transport
│   ├── KernelConfig.kt      mihomo 配置生成与分流规则
│   ├── KernelBackend.kt     controller 判活、经代理取出口
│   ├── CoreState.kt         跨进程运行状态
│   └── Build.kt             内核版本常量（关于页显示）
└── ui/
    ├── Theme.kt             双主题调色板与字体
    ├── Components.kt        卡片、八边形连接键、分段选择、标签栏
    ├── HomeScreen.kt        连接键 + 会话 + 流量 + 接入点
    ├── LogsScreen.kt        可筛选、可复制的运行日志
    ├── ModeScreen.kt        连接模式、节点表、测速、收藏
    ├── SettingsScreen.kt    接入点、外观、设备、关于
    ├── AboutScreen.kt       本程序、更新检查、项目链接、免责声明
    ├── Diagnostics.kt       复制诊断用的那段文本（设置页与关于页共用）
    └── WindgapApp.kt        品牌栏、标签栏、VPN 授权流程
```

## 测试

`app/src/test` 里五套纯 JVM 测试，不需要设备或模拟器：

- `CoreTest`：配置生成（地址族、全量路由、端口、脱敏）、时长格式、字节单位、接入点回退。
- `WarpRegistrarTest`：注册响应的扁平/带壳/错误三种形状、对端公钥不匹配时拒绝、配置能被后端解析。
- `ImportAndPathsTest`：wg-quick 与 JSON 导入、IPv6/DNS 主机名解析、探测顺序与预算。
- `ProbeAndPortTest`：`host:port` 解析的合法与非法输入、固定端口排序、测速排序规则。
- `KernelConfigTest`：配置生成（端口外置、url-test 组、DNS 绑定、分流规则、自定义域名）。
- `KernelVersionTest`：关于页展示的内核版本必须与 `bridge/go.mod` 一致。
- `ScreenSmokeTest`：在 Robolectric 真实窗口里把首页/模式/设置/日志/关于按手机尺寸组合一遍，
  捕捉编译器看不到的问题（资源缺失、主题读取、测量期异常）。

## 许可

GPL-3.0，全文见仓库根目录 `LICENSE`。

## 免责声明

完整条款见仓库根目录 [README 的「免责声明与合规提示」](../README.md#免责声明与合规提示)，
应用内「关于 → 免责声明」是同一份要点的精简版。要点：按「现状」提供、不担保可用性；
请在所在地法律允许的前提下使用（部分地区对加密隧道/VPN 类工具要求登记、许可或明确禁止）；
禁止用于违法用途；本程序不提供任何服务器出口，WARP 由 Cloudflare 提供；不收集遥测，配置与日志仅存本机。

内核模式打包的 mihomo（GPL-3.0）与官方 `com.wireguard.android:tunnel`（Apache-2.0），WireGuard 名称与 Android 隧道库版权归 WireGuard LLC；界面基于 Jetpack Compose 与 AndroidX（Apache-2.0）；字体 Barlow 采用 SIL OFL 1.1。完整清单与桌面端依赖一并列在根目录 README 的「许可与致谢」。
