# LanLink（Android）

局域网加密通道模块，独立 Gradle 工程，一个模块 `:link`（`org.caojun.lanlink`）。
只做「在同一 Wi-Fi 下找到另一台设备 → 首次数字比对配对 → 之后在加密通道里收发不透明字节」，
**不包含任何业务数据格式**：历史、书签、设置等由宿主注册路由后自己处理。

与 macOS 版 [`MacProjects/LanLink`](../../MacProjects/LanLink/README.md) 线协议逐字节一致，可以互相发现、配对和收发。

## 特性

- **设备身份**：首次启动生成 `deviceId` 和长期 ECDH P-256 密钥对，保存在应用私有 `SharedPreferences`（`lanlink`）。
- **自动发现**：NSD（Bonjour）广播/浏览服务类型由宿主传入（WebFilm 用 `_webfilm-sync._tcp`），也支持手动 `IP:端口`。
- **数字比对配对（SAS）**：两端显示同一组 6 位数字，用户比对一致后任意一端点「允许」即配对；不需要输码、扫码或相机权限。
- **加密通道**：握手后用 AES-256-GCM 加密所有业务帧，双向独立 nonce 计数；已配对设备的长期公钥固定（pin），未配对设备直接拒绝。
- **路由**：`register(route) { 请求 → 响应字节 }`；通道模块只搬字节，不解析负载。
- **持久加密会话与单向通知**：`openSession(...)` 建立一次握手后持续使用的加密会话，可连续 `send(route, payload)` 发单向 `NOTIFY` 帧；
  服务端 `registerNotify(route) { … }` 只回调不响应，异常不会断开连接；服务端 `stop()` 会关闭所有活动会话。
- **无第三方依赖**：`javax.crypto`、`ServerSocket`/`Socket`、`NsdManager`，HKDF 用 HMAC-SHA256 手写。

## 包结构

```
link/src/main/java/org/caojun/lanlink/
├── LanLink.kt          # Android 入口：组装 store / client / discovery / server（主线程回调）
├── Models.kt           # 错误、已配对设备、发现到的设备、待确认配对、配对会话、回调接口
├── Crypto.kt           # ECDH P-256、HKDF-SHA256、HMAC、AES-256-GCM、SAS
├── Wire.kt             # 线协议编解码、握手密钥派生、加密通道
├── FrameConnection.kt  # 长度前缀帧 + 收发超时 watchdog
├── Store.kt            # LanLinkStorage 接口、Prefs/File 实现、LanLinkStore
├── Client.kt           # 配对与路由请求（阻塞调用，配对回调走 Executor）
├── Server.kt           # 服务端：监听、路由、待确认配对、墓碑式拒绝
└── Discovery.kt        # NsdAdvertiser（广播）+ LanLinkDiscovery（发现）
```

## 使用（Android 宿主）

```kotlin
// 1. 创建（每个进程一个即可）
val lan = LanLink(context, serviceType = "_webfilm-sync._tcp", defaultDeviceName = "Android")

// 2. 客户端：发现 → 配对 → 请求
lan.discovery.start { peers -> /* List<LinkPeer>，含 deviceId / deviceName / host / port */ }
val session = lan.client.startPairing(peer.host, peer.port, peer.deviceName, listener = object : PairingListener {
    override fun onSas(session: PairingSession, sas: String) { /* 显示 sas，和对方屏幕比对 */ }
    override fun onPaired(session: PairingSession, device: TrustedDevice) { /* 配对完成，之后可直接 request */ }
    override fun onRejected(session: PairingSession, reason: String) {}
    override fun onFailed(session: PairingSession, error: LanLinkException) {}
})
// 用户确认数字一致：
session.approve()   // 或在 Mac 端确认，手机会自动完成

// 3. 已配对设备之间收发业务字节（请在 IO 线程调用）
val response = lan.client.request(host, port, route = "history/sync", payload = bytes)

// 3.1 持久加密会话：一次握手后连续发送单向 NOTIFY（如无线触摸板动作）
val link = lan.client.openSession(host, port, listener = object : SessionListener {
    override fun onClosed(error: LanLinkException?) {
        // 对端断开或连接异常；本端主动 close() 不回调
    }
})
link.send("touchpad/control", actionBytes)
link.close()

// 4. 服务端（可选，Android 也可以当被连接的一方）
val server = lan.createServer()
server.listener = object : ServerListener {
    override fun onPendingPairing(pairing: PendingPairing) { /* 显示 pairing.sas + 允许/拒绝 */ }
    override fun onPaired(device: TrustedDevice) {}
}
server.register("history/sync") { request -> handle(request.payload) }
server.registerNotify("touchpad/control") { request -> handleAction(request.payload) }
val port = server.start()   // 默认 51888，占用时顺延；阻塞，请在 IO 线程调用
```

- `LanLinkClient(store, callbackExecutor)` / `LanLinkServer(store, serviceType, advertiser, callbackExecutor)` 可以脱离 Android 使用（单测里用 `FileLanLinkStorage` 和直接执行的 Executor）。
- 历史记录最多 100 条之类的内存控制由宿主决定；服务端请求体上限 16 MB。

## 配对与安全

1. 发现/手动地址得到对方 `host:port`，客户端发起 `HELLO(intent=pair)`，带自己的长期公钥和临时公钥。
2. 服务端回 `HELLO_ACK`（自己的长期公钥 + 临时公钥），双方计算：
   - `ikm = ee || ss || es || se`（临时-临时、长期-长期、临时-长期、长期-临时 四次 ECDH 的 X 坐标）
   - `th = SHA-256("webfilm-lanlink-v1" || HELLO || HELLO_ACK)`
   - `prk = HKDF-Extract(salt = th, ikm)`，再派生 `auth / c2s / s2c / sas(4 字节)` 四个密钥
   - SAS = 4 字节大端整数 `% 1_000_000`，补零成 6 位
3. 双方交换 HMAC 认证帧（`client` / `server`），证明各自持有长期私钥；此时两端显示同一个 SAS。
4. 中间人分别与两端握手时，两端算出的 SAS 不同，用户比对即可发现；确认后任一端发送 `PAIR_ACCEPT`（HMAC 认证），双方把对方长期公钥写入已配对列表。
5. 之后会话模式：`HELLO(intent=session)` 要求客户端公钥已在服务端已配对列表；服务端 `HELLO_ACK` 公钥也必须和客户端保存的一致；握手后所有帧为 `nonce(12) || AES-256-GCM(密文+tag)`，计数器严格递增，重放/篡改直接断开。

## 线协议摘要

- 帧：4 字节大端长度 + 负载（上限 16 MB）。
- 消息首字节类型：`0x01 HELLO`、`0x02 HELLO_ACK`、`0x03 CLIENT_AUTH`、`0x04 SERVER_AUTH`、`0x05 PAIR_ACCEPT`、`0x06 PAIR_REJECT`、`0x7F ERROR`；加密通道内：`0x20 REQUEST`（route + payload）、`0x21 RESPONSE`（status + payload）、`0x22 NOTIFY`（route + payload，单向无响应）。
- 字符串：u16 大端长度 + UTF-8（上限 512 字节，设备名建议 ≤ 60 字节）。
- 错误码：1 未配对、2 未开启配对、3 认证失败、4 版本不一致、5 请求格式错误、6 超时、7 被拒绝、8 无路由、9 处理失败、10 数据过大、11 加密校验失败、12 其他。

## 测试

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :link:testDebugUnitTest
```

单测覆盖：HKDF/SAS/AES-GCM 基础、中间人两端 SAS 不一致、跨端互操作固定向量（与 macOS 版测试使用同一组固定密钥和期望密钥）、未配对请求被拒、拒绝配对、手机端确认配对、已配对加密路由往返、未知路由、服务端确认配对、持久化与移除设备后再次被拒；
持久会话覆盖连续 NOTIFY、与普通 request 共存、主动 close 不回调、服务端停止触发 `onClosed`。

## 已知限制

- 服务端同一时间只能跑一个实例；配对请求默认 120 秒过期，期间未确认自动拒绝。
- NSD 在多播被屏蔽的路由器/AP 隔离网络下可能发现不到，此时用手动 `IP:端口` 配对（仍走 SAS 校验）。
- 服务广播的 `serviceName` 使用设备名，系统可能因重名自动改名；身份以 TXT 里的 `id` 为准。
- 不做证书/TLS，安全性来自 ECDH + SAS 确认 + 长期公钥固定 + AES-GCM。
- Android 17（targetSdk 37）起本地网络访问需要 `ACCESS_LOCAL_NETWORK` 运行时权限；当前 `targetSdk 36` 随 `INTERNET` 授予，无需额外处理。
