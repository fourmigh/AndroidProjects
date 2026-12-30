# Nudgelane 代理分流诊断交接（2026-12-30）

## 目标

- 代理开启时：**名单内应用走代理并正常联网；名单外应用直连并正常联网**。
- Google 三件套（`com.android.vending` / `com.google.android.gms` / `com.google.android.gsf`）默认固定进名单且不可取消。
- 重点验收：Google Play 商店可用（搜索、详情页），浏览器（Chrome 等）可用，普通应用直连正常。
- 代码尽量简单，最终要清理所有诊断代码。

## 设备与环境

- 设备：NX789J，Android 16（API 36），RedMagicOS 11.0.15MR，屏幕 1216x2688。
- ADB 无线 serial：`adb-FY2431110370-rrfyNf._adb-tls-connect._tcp`（换电脑后重新配对连接即可）。
- 工作目录：`F:\Github\AndroidProjects`（包含 `Nudgelane/`、`MihomoKit/` 两个子项目，根仓库有未提交改动）。
- Go 1.27.5 装在 `F:\Go`，`gobind`/`gomobile` 在 `F:\GoPath\bin`；`JAVA_TOOL_OPTIONS=-Dfile.encoding=UTF-8`。
- Nudgelane 设备 UID 为 `10707`；Chrome UID `10561`；GMS/GSF 共享 UID `10374`。
- **重要：根仓库 `F:\Github\AndroidProjects` 目前是脏工作区，未提交。换电脑前必须 commit/push 或完整拷贝工作区（包括 `MihomoKit/mihomo/libs/libcore.aar`，若未被 git 跟踪也要带上）。**

## 最核心的当前结论（比之前所有猜想都更接近根因）

VPN 开启后，系统层和 mihomo 内核大体正常：

- mihomo 控制器 `/dns/query` 正常；
- `Outline` 节点测速正常（~200-300ms）；
- 经 TUN 的 `curl http://1.1.1.1/`、`https://example.org/` 正常（mihomo 日志 `[TCP] ... using DIRECT`）；
- 高德地图等普通应用内容加载正常，微信等后台流量能大量直连；
- **但所有浏览器（Chrome / Brave / Quark / Nubia 浏览器）都打不开网页**，Chrome 固定 `ERR_CONNECTION_REFUSED`。

通过 Chrome 命令行开启 netlog 后，确认失败点不是 mihomo 规则，而是 **Chrome 的网络服务在发 socket 时就被系统拒绝**：

1. Chrome 使用自己的内置 DNS 客户端，直接发 UDP 到系统 DNS（VPN 开启时是 `172.19.0.2:53`；后来把 VPN DNS 改为 `8.8.8.8` 后是 `8.8.8.8:53`）。
   - netlog 显示 `UDP_CONNECT` 成功，但紧接着 `UDP_SEND_ERROR net_error=-10`（`ERR_ACCESS_DENIED`，对应系统 `EACCES`）。
   - 关闭 VPN 时，Chrome 内置 DNS 直接向 WiFi DNS `202.96.209.5:53` 发 UDP 是成功的，能正常解析并加载 `https://example.org/`。
   - 改成公网 `8.8.8.8` 作为 VPN DNS 后，Chrome 依然 `UDP_SEND_ERROR -10`，所以**不是私网 IP / Local Network Protection 的问题**。
2. Chrome 的 TCP connect 在 VPN 开启时立即失败（约 1ms）：
   - 访问 fake-ip（例如 `198.18.0.146:443`）得到 `os_error=111`（`ECONNREFUSED`，`net_error=-102`）。
   - 之前测 LAN IP `192.168.16.44:8124/8125` 也一样立即 refused；而同一时刻 `adb shell curl` 访问同一地址是 200，Python 服务器日志能看到 shell 请求，却看不到 Chrome 请求；mihomo `/logs` 里没有 Chrome 的连接记录。
3. Chrome 的代理配置解析为 `DIRECT`（netlog 明确显示 `proxy_info=DIRECT`、`proxy_chain=[direct://]`），**已排除本地代理/系统代理/CMFA 残留代理**（`settings get global http_proxy` 为 null，VPN LinkProperties 无 HttpProxy，扫描 7890/7891/1080 等常见本地代理端口均无命中）。
4. Chrome 访问 `http://127.0.0.1:8123/`（adb reverse 到 PC HTTP 服务）是正常的，说明 Chrome 自身可用、loopback 正常。
5. 关闭 VPN 时 Chrome 完全正常（能打开 `https://1.1.1.1/`、`https://example.org/`）。

**结论方向**：Chrome（以及其他 Chromium 系浏览器）在 VPN 开启时，其 socket 的 UDP send / TCP connect 在到达 TUN 之前就被 Android/ROM 拒绝或失败；不是 mihomo 规则解析错误，也不是 DNS 上游慢。需要继续查系统为什么对 Chrome 的网络服务返回 `EACCES`/`ECONNREFUSED`，或者换一种 TUN/VPN 架构避开它。

### 之前排除过的假设（避免重复走弯路）

- TUN 栈 `mips/gvisor/mixed/system`：都试过，Chrome 仍失败；`gvisor` 下已确认 DNS/节点/curl 都正常但 Chrome 仍 refused。
- `fake-ip` / `redir-host`：都失败；且 fake-ip 关闭后 Chrome 仍然报 `ERR_CONNECTION_REFUSED`。
- IPv6 开/关、MTU 1500/9000、`setBlocking(true/false)`、`allowBypass` 开/关：都不是根因。
- 自身包含/排除在 VPN 内：之前排除自身时因 `protect` 被注释/未生效导致 DNS 超时，容易误判；恢复 `protect` 且自身在 VPN 内时内核出站正常。目前自身未排除（见下）。
- `run-as org.caojun.nudgelane curl` 不能作为网络探针：`run-as` 进程受 SELinux 限制，**VPN 关闭时也连不上网**。
- CMFA（Clash Meta for Android）全量 raw TUN 也复现 Chrome 失败；但 CMFA 关闭系统代理时同样是 refused，说明不是 Nudgelane 独有。
- Outline 官方客户端（用户之前确认可用）不是 mihomo/sing-tun 架构，走的是它自己的 tun2socks 转发，尚未重新安装对照。
- **注意测试服务端口**：曾用 `192.168.16.44:8124` 做 Chrome 测试但当时 PC 上 Python 服务器没开，那次 `ECONNREFUSED` 是正常结果，不能作为证据；后续必须确认服务确实在运行并先用 `curl` 验证。
- 已观察到 `VpnTransportInfo{bypassable=false}` 曾让被排除应用无法联网（VPN 非绕过模式），已用 `builder.allowBypass()` 改为 `bypassable=true`；但 Chrome 仍失败，排除该原因。

## 当前代码/设备状态（诊断中，不是可交付版本）

### 设备当前状态（最后确认时）

- Nudgelane VPN 最后一次测试时处于**连接中**（VPN on，mihomo `MATCH,DIRECT`，全量应用含自身）。晚上继续前建议先确认/断开。
- 设备 `files/mihomo/tun_stack.txt` = `mips`。
- 设备 `files/mihomo/debug_allowed.txt` = 空文件（存在时覆盖 `proxyPackages` 为空，因此目前只有 `MATCH,DIRECT`）。
- 设备 `files/mihomo/protect_debug.log` = 最近一次连接写入的 `protect` 诊断记录（每次连接最多写 30 行，不会自动清空，需手动清）。
- Chrome 临时调试配置仍在手机上：
  - `setprop log.tag.chromium VERBOSE` 已设置（重启手机后失效）；
  - Chrome flags 已开启 `chrome://flags/#enable-command-line-on-non-rooted-devices`（Enable command line on non-rooted devices = Enabled）；
  - `/data/local/tmp/chrome-command-line` 当前内容约为 `chrome --enable-logging --v=2 --log-net-log=/storage/emulated/0/Download/netlog.json --net-log-capture-mode=Everything`（还带过 `--disable-features=HttpsFirstMode`；注意这个文件在 Chrome 重启后生效）；
  - `/sdcard/Download/netlog.json` 有最新 netlog（可直接 `adb pull`）。
- CMFA 已 force-stop；其设置之前被测试改动过：访问控制模式曾改为「允许所有应用」、系统代理恢复开启，需在收尾前确认改回「仅允许已选择的应用」。
- Nudgelane 诊断构建已安装（最新一次只改了 `TUN_DNS4=8.8.8.8` 并重编）。

### 源码当前临时改动（收尾时必须清理/恢复）

- `MihomoKit/mihomo/src/main/kotlin/org/caojun/mihomokit/MihomoVpnService.kt`
  - `Core.setProtect(protector)` 正常启用；`protector` 里加了临时的 `protect_debug.log` 记录（最多 30 条，`fd/ok/err`）。**这是诊断代码，最终删掉。**
  - `builder.allowBypass()` 已加入（当前用于 bypassable=true）。
  - `.setBlocking(false)`、MTU `1500`（临时实验值）。
  - 自身没有排除：`// runCatching { builder.addDisallowedApplication(packageName) }` 被注释（全量包含自身，靠 `protect()` 防回环）。
- `MihomoKit/mihomo/src/main/kotlin/org/caojun/mihomokit/VpnModels.kt`
  - `TUN_DNS4 = "8.8.8.8"`（为验证 Chrome 直接 UDP DNS 被拒绝是否与私网 DNS 有关而改，仍失败；最终要决定用回 `172.19.0.2` 或其他方案）。
  - `VpnOptions.mtu = 1500`，`DEFAULT_MTU = 1500`。
- `Nudgelane/core/src/main/kotlin/org/caojun/nudgelane/core/config/MihomoConfigBuilder.kt`
  - `find-process-mode: off`（诊断，导致 `PROCESS-NAME` 规则目前不生效；最终要改回 `always` 或确定其它方案）。
  - `enhanced-mode: fake-ip`；DNS 上游 `223.5.5.5`/`119.29.29.29`；`tun.dns-hijack: any:53`；规则是 `PROCESS-NAME,<pkg>,PROXY` + `MATCH,DIRECT`。
  - `mixedPort` 参数默认 0，已无 HTTP 代理；`MihomoConfigBuilderTest` 仍断言 `find-process-mode: always`，当前源码为 off 时 core 测试会失败。
- `Nudgelane/app/src/main/kotlin/org/caojun/nudgelane/AppViewModel.kt`
  - 读取 `files/mihomo/debug_allowed.txt`（存在时覆盖 proxyPackages；空文件=空名单）；
  - `enableIpv6 = false` 两处（注释 `DIAGNOSTIC`）；
  - 其它：固定 Google 三件套、白名单合并、自动重连、锁图标 UI 均已完成。
- `MihomoKit/mihomo/src/main/golang/core/core.go`
  - `Core.start` 读取 `homeDir/tun_stack.txt` 切换 `mips/gvisor/mixed/system`（默认 mips）；
  - `SetProtect`、`SetPackageResolver`、`SetSocketUidResolver` 已实现；`SocketUidResolver` 用 `getConnectionOwnerUid` + `getPackagesForUid`，共享 UID 优先返回白名单内包名。
- 根仓库未提交改动文件（`git status`）：
  - `MihomoKit/README.md`
  - `MihomoKit/mihomo/src/main/golang/core/core.go`
  - `MihomoKit/mihomo/src/main/kotlin/org/caojun/mihomokit/{ControllerClient.kt, MihomoVpn.kt, MihomoVpnService.kt, VpnModels.kt}`
  - `MihomoKit/tools/build-mihomo-aar.sh`
  - `Nudgelane/README.md`
  - `Nudgelane/app/src/main/kotlin/org/caojun/nudgelane/{AppViewModel.kt, ui/AppRoot.kt, ui/apps/AppsScreen.kt}`
  - `Nudgelane/app/src/main/res/values{,-zh-rCN}/strings.xml`
  - `Nudgelane/core/build.gradle.kts`
  - `Nudgelane/core/src/main/kotlin/org/caojun/nudgelane/core/config/RuleProviderBuilder.kt -> MihomoConfigBuilder.kt`
  - `Nudgelane/core/src/test/.../MihomoConfigBuilderTest.kt`、新增 `OutlineKeyParserTest.kt`、删除旧 `OutlineVectorsTest.kt`/`RuleVectorsTest.kt`
  - `README.md`
  - 另有本文件 `Nudgelane/HANDOFF.md`（未跟踪）。
  - `F:\Github\Nudgelane\README.md` 也有改动（另一个仓库，独立 git）。

## 下一步计划（按优先级）

1. **恢复/确认测试现场**
   - 连接手机 ADB；确认 Nudgelane VPN 状态（当前可能还连着且为诊断构建）。
   - 确认未安装/未运行其它 VPN（CMFA 已 force-stop）。
   - 若继续 Chrome 诊断，保持 Chrome 命令行和 `log.tag.chromium` 配置（重启手机后要重新 `setprop`，命令行标志在 flags 持久化后仍有效）。
2. **先查清 Chrome 在 VPN 下 UDP/TCP 被系统拒绝的真实原因**（当前最优先）
   - 在 Nudgelane 里加一个**临时 Java/Kotlin socket 诊断**（AppViewModel 或普通 Activity）：VPN 开启后分别执行：
     - `DatagramSocket().send(DatagramPacket(..., 8.8.8.8, 53))` / `InetAddress.getByName("example.org")`；
     - `Socket().connect(InetSocketAddress("192.168.16.44", 8125))` 到 PC 上已启动的 Python HTTP 服务。
     看普通 app 自己的直接 UDP/TCP 是否也 `EACCES`/`ECONNREFUSED`。
     - 若普通 app 正常、只有 Chrome/Chromium 浏览器失败：重点查 Chrome 的 `privileged_process0` / Chromium Android Network API（是否调用 `Network.bindSocket`、`setNetworkForSocket`、多网络绑定等）。
     - 若普通 app 也失败：说明是 VPN 配置/ROM 对该类 socket 的策略，继续查系统层。
   - 尝试用 Chrome 命令行禁用内置异步 DNS/QUIC 做对照：
     - `--disable-features=AsyncDns`（强制系统解析器，具体 feature 名在 Chrome 159 可能不同，可尝试 `--disable-features=AsyncDns,UseDnsHttpsSvcb,UseDnsHttpsSvcbAlpn,HttpsFirstMode`；或先只加 `--disable-quic`）；
     - 对比 netlog 是否还出现 `UDP_SEND_ERROR -10`，以及 TCP 是否还 refused。
   - 查 ROM/系统层：
     - `dumpsys netd`、`dumpsys connectivity`、`logcat -b all`（看是否有 firewall/BPF/AVC 日志）；
     - 排查 RedMagic/Nubia 的「应用联网控制 / 网络加速 / 双通道」：`settings list global | grep -iE 'networkacc|accel|dual'` 中 `nubia_networkacc_onoff=0`、`db_name_game_network_acceleration_sdk=0`，但可继续查对应服务/设置是否对浏览器生效；
     - 设备无 root（`su` 不存在，`adb root` 不可用），`iptables`/`tcpdump` 不可直接使用。
   - **复现 Outline 官方客户端做对照**（如果仍找到安装包/能重装）：用 Chrome 访问同一 URL，抓 `adb shell dumpsys connectivity` 的，对比其 VPN LinkProperties / `VpnTransportInfo` / UIDs / DNS / MTU / allowBypass，以及 Chrome netlog 是否正常；这是判断“换 TUN 方案能否解决”的关键依据。
3. **根据第 2 步结果选方案**
   - 如果问题可通过 VPN 参数/Chrome 设置解决（例如禁用 Chrome 内置 DNS、系统 DNS 走 netd、特定 Builder 选项）：直接修 Nudgelane/MihomoKit，恢复 `find-process-mode: always` 后验证 `PROCESS-NAME` 分流。
   - 如果确认 mihomo/sing-tun 在当前 ROM/Android 16 上与浏览器不兼容：
     - 候选 A：沿用 Outline 风格 —— 自己建立 VpnService TUN（参考 Outline 的 Builder 配置：`10.111.222.1/24`、DNS `169.254.113.53`、MTU 1500、`setBlocking(true)`、排除自身），用 tun2socks（lwIP/go-tun2socks 等）把 TUN 流量转给 mihomo 本地 SOCKS/HTTP（mihomo 不直接持有 TUN fd），规则/分流仍由 mihomo 控制；
     - 候选 B（先小验证）：名单内应用使用 `addAllowedApplication` 白名单 + VPN 附加本地 HTTP 代理（`setHttpProxy` + mihomo mixed-port），先验证 Play Store 搜索是否认系统 HTTP 代理；若不认再走 A。
   - 不论哪种方案，最终都要用**真实 Play Store 搜索/详情页**和**名单内/名单外应用**做端到端验收；不要用缓存首页判断。
4. **恢复 `PROCESS-NAME` 分流并做全链路验证**
   - 将 `find-process-mode` 改回 `always`；把 `debug_allowed.txt` 写入一个测试包名（如 `com.tencent.mm` 或 `com.autonavi.minimap`），抓 `/logs?level=debug` 和 `/connections` 确认 `PROCESS-NAME,<pkg>,PROXY` 命中且实际能通。
   - 恢复完整名单（Google 三件套 + Chrome/Quark 等）并检查共享 UID 10374 的包名优先解析逻辑（`getPackagesForUid(10374)` 返回多个包，优先白名单内包名）。
   - 若浏览器仍不行，先用 Play Store + 名单内普通应用验证代理链路，再决定浏览器兼容方案。

## 收尾清理清单（定案后必做）

- 删除 `MihomoVpnService.kt` 中 `protect_debug.log` 诊断代码与 `protectAttempts`；清理设备 `files/mihomo/protect_debug.log`。
- 移除 `debug_allowed.txt` / `tun_stack.txt` 诊断 override（固定最终 TUN 栈、固定真实白名单），删除设备上这两个文件。
- 决定并固定：自身是否排除（若最终方案允许，建议 `addDisallowedApplication(packageName)` 或与最终 TUN 方案一致）、`allowBypass`、MTU、IPv6、`setBlocking`、`TUN_DNS4` 地址、`find-process-mode`。
- 删除 `AppViewModel.kt` 的 `debugAllowed` / `enableIpv6 = false` 诊断参数与注释。
- `MihomoConfigBuilderTest` 与最终 `find-process-mode` 对齐（目前断言 `always`）。
- 若改过 Go（`core.go` / `mihomo-src`），重新构建 `MihomoKit/mihomo/libs/libcore.aar` 并确认 APK 使用新 AAR。
- 更新 README：`Nudgelane/README.md`、`MihomoKit/README.md`、`F:\Github\AndroidProjects\README.md`、`F:\Github\Nudgelane\README.md`。
- 清理手机调试痕迹：
  - 删除 `/sdcard/Download/netlog.json`；
  - 删除 `/data/local/tmp/chrome-command-line`；Chrome flags 里关闭 `enable-command-line-on-non-rooted-devices`；`setprop log.tag.chromium` 重启即失效；
  - 确认 CMFA 访问控制模式恢复为「仅允许已选择的应用」、系统代理状态符合预期。
- 最后做一次干净安装/卸载重装 + 真机端到端验证：代理开启时名单内（含 Play 商店搜索）走代理正常、名单外直连正常；关闭代理恢复正常。

## 常用命令与操作备忘

- ADB：`E:\Android\Sdk\platform-tools\adb.exe`（换电脑按本机 SDK 路径调整）。
- 构建 APK（在 `F:\Github\AndroidProjects\Nudgelane`）：
  ```powershell
  .\gradlew.bat :app:assembleDebug --console=plain --no-daemon --max-workers=2
  ```
  产物：`F:\Github\AndroidProjects\Nudgelane\app\build\outputs\apk\debug\app-debug.apk`
- 构建 libcore.aar（若改 Go）：见 `MihomoKit/tools/build-mihomo-aar.sh` 与 `MihomoKit/README.md`。
- 连接 Nudgelane VPN：
  - `am start -n org.caojun.nudgelane/.MainActivity` 后，用 `uiautomator dump` 匹配 `text="连接"` 的 bounds 中心点击（当前布局约 `(608, 688)`）；断开同理找 `text="断开"`。
- 诊断文件写入设备（`run-as`）：
  ```powershell
  adb shell "run-as org.caojun.nudgelane sh -c 'echo mips > files/mihomo/tun_stack.txt; : > files/mihomo/debug_allowed.txt; rm -f files/mihomo/protect_debug.log'"
  ```
- 读取配置与控制器：
  ```powershell
  adb shell "run-as org.caojun.nudgelane cat files/mihomo/config.yaml"
  ```
  找到 `external-controller: "127.0.0.1:<port>"` 与 `secret: "..."`；`adb forward tcp:<port> tcp:<port>` 后可用 curl 调：
  - `GET /connections`
  - `GET /logs?level=debug`（流式，可用 `--max-time` 写文件）
  - `GET /dns/query?name=example.org&type=A`
  - `GET /proxies/Outline/delay?url=http%3A%2F%2Fwww.gstatic.com%2Fgenerate_204&timeout=5000`
  - 注意 curl header 用 `-H ('Authorization: Bearer ' + $secret)` 避免 PowerShell 拆参数。
- Chrome netlog 复现：
  ```powershell
  # 手机 Chrome flags 已启用命令行；设置命令行文件后 force-stop 再启动
  adb shell "echo 'chrome --enable-logging --v=2 --log-net-log=/storage/emulated/0/Download/netlog.json --net-log-capture-mode=Everything' > /data/local/tmp/chrome-command-line; chmod 644 /data/local/tmp/chrome-command-line"
  adb shell "rm -f /sdcard/Download/netlog.json; am force-stop com.android.chrome"
  adb shell "am start -a android.intent.action.VIEW -d 'http://<PC_IP>:<PORT>/' -n com.android.chrome/com.google.android.apps.chrome.Main"
  adb pull /sdcard/Download/netlog.json F:\Temp\netlog.json
  ```
  - 若换电脑后手机 Chrome flags 失效：`setprop log.tag.chromium VERBOSE`，并在 Chrome 地址栏打开 `chrome://flags/#enable-command-line-on-non-rooted-devices` 选 Enabled 后重启 Chrome。
  - netlog 文件是「逐事件流式写出」，Chrome 运行中直接 pull 可能是截断 JSON；用下面脚本按行解析（已容错最后一行），或先关闭 Chrome 再拉取。
- netlog 解析脚本（可另存到新电脑 `F:\Temp\parse-netlog.js`，路径参数用实际 netlog 文件）：
  ```js
  const fs = require('fs');
  const file = process.argv[2];
  let text = fs.readFileSync(file, 'utf8');
  const evKey = text.indexOf('"events"');
  if (evKey < 0) process.exit(1);
  const evIdx = text.indexOf('[', evKey);
  const constants = JSON.parse(text.slice(0, evKey).replace(/,\s*$/, '') + '}').constants;
  const types = {}, stypes = {};
  for (const [k, v] of Object.entries(constants.logEventTypes)) types[v] = k;
  for (const [k, v] of Object.entries(constants.logSourceType)) stypes[v] = k;
  const events = [];
  for (const line of text.slice(evIdx + 1).split(/\r?\n/)) {
    let s = line.trim().replace(/,\s*$/, '');
    if (s.startsWith('{') && s.endsWith('}')) {
      try { events.push(JSON.parse(s)); } catch (e) {}
    }
  }
  for (const e of events) {
    const t = types[e.type] || e.type, st = stypes[e.source.type] || e.source.type;
    const p = e.params || {};
    const s = Object.entries(p).map(([k, v]) => `${k}=${typeof v === 'string' ? v : JSON.stringify(v)}`).join(' ').slice(0, 400);
    console.log(`${e.time} [${st}#${e.source.id}] ${t} p${e.phase} ${s}`);
  }
  ```
  之后重点 grep：`UDP_SEND_ERROR`、`TCP_CONNECT_ATTEMPT`、`os_error`、`net_error=-10`、`net_error=-102`、`DNS_CONFIG_CHANGED`、`PROXY_RESOLUTION_SERVICE_RESOLVED_PROXY_LIST`。
- `/proc/net/tcp` 快速采样（在设备内循环，避免 `ss` 太慢）：
  ```sh
  (while [ $(stat -c %s /data/local/tmp/tcp.txt 2>/dev/null || echo 0) -lt 500000 ]; do cat /proc/net/tcp >> /data/local/tmp/tcp.txt; done) &
  ```
  解析时字段顺序：`sl local_address rem_address st ... uid ... inode`（uid 为第 8 列，1-based 包含 `sl` 时是 `$f[7]`）。
