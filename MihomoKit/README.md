# MihomoKit

工作区级的 Android 库：把 [mihomo](https://github.com/MetaCubeX/mihomo) 内核封装成 `VpnService` + 最小 Kotlin API，
供 Nudgelane 以及其它需要内嵌 mihomo 的工程复用。

- 内核版本固定为 `v1.19.36`（见 `mihomo/src/main/golang/go.mod`），源码固定在 `mihomo/src/main/golang/mihomo-src/` 并包含四处 Android 适配修改（见下文“对 mihomo 的修改”）。
- 内核通过 gomobile 编译为 `libcore.aar`，**产物不入库**，由脚本按固定版本可复现地生成。
- 许可证：GPL-3.0；内嵌 mihomo 同样为 GPL-3.0，分发时需遵守对应条款（见仓库根目录 `THIRD_PARTY_NOTICES.md` 与本文件末尾）。

## 目录结构

```
MihomoKit/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml
├── tools/build-mihomo-aar.sh      # 编译 libcore.aar
└── mihomo/                        # Android Library（:mihomo）
    ├── build.gradle.kts
    ├── consumer-rules.pro
    ├── libs/                      # 构建产物目录（.gitignore）
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── golang/            # Go 封装（package core）、go.mod/go.sum
        │   │   └── mihomo-src/    # 固定 v1.19.36 源码 + 四处 Android 适配修改
        │   ├── kotlin/org/caojun/mihomokit/
        │   └── res/               # 前台通知文案（中/英）
        └── test/                  # ControllerClient 等单测
```

## 在宿主工程中引用

`settings.gradle.kts`（宿主工程的 version catalog 需提供本模块使用的 `libs` 别名，与 ComposeWidgets / ShizukuKit 的做法一致）：

```kotlin
include(":mihomo")
project(":mihomo").projectDir = file("../MihomoKit/mihomo")
```

`app/build.gradle.kts`：

```kotlin
implementation(project(":mihomo"))
```

先确保已生成 `MihomoKit/mihomo/libs/libcore.aar`（见下一节），否则 Gradle 会提示找不到该文件。

## 编译 libcore.aar

依赖：

- Go 1.26+（`go` 在 PATH，或位于 `$HOME/.local/go/bin`；Windows 可把 Go、`GOPATH`、`GOCACHE` 都放到空间充足的非 C 盘，
  例如 `F:\Go`、`F:\GoPath`、`F:\GoCache`，并把 `F:\Go\bin`、`F:\GoPath\bin` 加入 PATH）
- `gomobile` / `gobind`：`go install golang.org/x/mobile/cmd/gomobile@latest golang.org/x/mobile/cmd/gobind@latest`
  （安装到 `$GOPATH/bin`，如 `F:\GoPath\bin`）
- Android NDK（默认从 `$ANDROID_HOME/ndk` 取最新版本，或用 `ANDROID_NDK_HOME` 指定；已验证版本 `27.2.12479018`，`27.0.12077973` 也可用）
- JDK 17+（用于 gomobile 生成 Java 绑定；macOS 默认取 Android Studio 自带 JBR）
- Windows 下用 Git Bash 运行脚本；脚本已为 javac 设置 `JAVA_TOOL_OPTIONS=-Dfile.encoding=UTF-8`，避免中文注释按 GBK 解码失败

```bash
MihomoKit/tools/build-mihomo-aar.sh
```

可选环境变量：

| 变量 | 说明 | 默认 |
|---|---|---|
| `GOMBILE_TARGETS` | gomobile `-target` | `android/arm64,android/arm,android/amd64` |
| `ANDROID_API` | 最低 Android API | `26` |
| `ANDROID_NDK_HOME` | NDK 路径 | `$ANDROID_HOME/ndk` 下最新 |
| `GOPROXY` / `GOSUMDB` | Go 模块代理 | `https://goproxy.cn,direct` / `sum.golang.google.cn` |

脚本输出 `mihomo/libs/libcore.aar`（以及 `libcore-sources.jar`）；构建参数包含 `-tags with_gvisor`、`-trimpath`、`-ldflags "-s -w"`。
升级 mihomo 时修改 `mihomo/src/main/golang/go.mod` 中的版本并重新运行脚本与单测。

## Kotlin API

```kotlin
// 1. 申请系统 VPN 授权（返回 null 表示已授权）
val prepareIntent = MihomoVpn.createPrepareIntent(context)

// 2. 启动：传入 YAML、loopback 控制器地址与可选项
val controller = ControllerInfoFactory.ephemeral() // 随机端口 + 随机 secret
MihomoVpn.start(
    context,
    configYaml,
    controller,
    VpnOptions(sessionName = "Nudgelane", allowedPackages = listOf("com.example.browser")),
)

// 3. 观察状态
val state: StateFlow<VpnState> = MihomoVpn.state // Disconnected / Connecting / Connected(controller) / Failed(reason)

// 4. 断开
MihomoVpn.stop(context)

// 5. 可选：宿主自行使用 rule-provider 时，热更新本地规则（不重建 VPN）
ControllerClient(controller).updateRuleProvider("my-rules")
```

- `MihomoVpn.homeDir(context)`：内核 home 目录（`filesDir/mihomo`）。YAML 里相对路径文件（如 `rule-providers.path`）放在这里。
- `MihomoVpnService` 自己创建 TUN（默认 IPv4 `172.19.0.1/30` + DNS `172.19.0.2`，IPv6 可选 `fdfe:dcba:9876::1/126`），把 fd 交给内核。
  只有 `VpnOptions.allowedPackages` 中成功加入的已安装应用进入 VPN；**宿主自身与名单外应用直连**，不经过 VPN。
  内核出站 socket 通过 `VpnService.protect(fd)` 保护（服务在启动内核前调用 `Core.setProtect` 注册），避免回环；
  不使用 YAML 的 `interface-name` / `SO_BINDTODEVICE`，因此切换网络不需要更新配置。
  如果没有任何应用成功加入（`allowedPackages` 为空或其中的应用都未安装），服务会拒绝建立 TUN，
  避免系统因“未调用过 addAllowedApplication”而把 VPN 当成对所有应用生效。
- 名单变化需要重建 VPN（`VpnService` 的 allowed-apps 在 `establish()` 时固定）；宿主可自行做防抖后 `stop` → `start`。
- 内核侧强制覆盖 YAML 的 `tun` 段：`stack: gvisor`、`file-descriptor: <fd>`、`auto-route: false`、`auto-detect-interface: false`、`dns-hijack: any:53`。因此 `gvisor` 栈必须通过 `-tags with_gvisor` 编译。
- 内核以 `find-process-mode: always` 运行时，`PROCESS-NAME` 通过两个宿主回调解析：
  `Core.setSocketUidResolver`（Android 10+ 调 `ConnectivityManager.getConnectionOwnerUid` 查连接五元组所属 uid）与
  `Core.setPackageResolver`（`PackageManager.getPackagesForUid(uid)` 查包名）。这两个回调需要宿主自行注册；
  当前 Nudgelane 使用 allowed-apps 白名单并设置 `find-process-mode: off`，不注册它们。Android 8/9 上 uid 解析退回 mihomo 原生的 netlink/proc 方案。
- 启动后 `Core.start` 会检查 TUN 是否真正启用；失败时返回包含内核日志的错误，并进入 `VpnState.Failed`。
- 模块清单自动合并所需权限与组件：`INTERNET`、`ACCESS_NETWORK_STATE`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`、`POST_NOTIFICATIONS`，以及带 `BIND_VPN_SERVICE`、`foregroundServiceType="specialUse"` 的 `MihomoVpnService` 声明。宿主无需重复声明。
- 前台通知文案在模块自己的 `res/values/strings.xml` 与 `res/values-zh-rCN/strings.xml`，宿主可通过 `VpnOptions.notificationTitle/notificationText` 覆盖（当前仅首次通知使用）。

### 配置要求（宿主生成 YAML 时）

- `external-controller` 必须是 `127.0.0.1:<port>`，`secret` 使用 `ControllerInfo` 的值，且 `allow-lan: false`、`bind-address: 127.0.0.1`。
- 按应用分流推荐直接使用 `VpnOptions.allowedPackages`：由系统 allowed-apps 决定哪些应用进入 VPN，
  进入内核的流量全部走代理（YAML 里 `MATCH,PROXY`）；名单变化需要重建 VPN，不需要 `find-process-mode` 或 `PROCESS-NAME`。
- 如果宿主需要在内核内按规则分流，也可以使用本地 `rule-provider`（`type: file`、`behavior: classical`、`path: ./<name>.yaml`），
  列表增删后重写文件并调用 `ControllerClient.updateRuleProvider` 即可热生效；Nudgelane 当前不使用这种方式。
- 宿主生成 YAML 的参考实现见 Nudgelane 工程的 `core` 模块（`MihomoConfigBuilder`）。

## 自测

```bash
cd AndroidProjects/MihomoKit
./gradlew :mihomo:testDebugUnitTest
```

单测覆盖 `ControllerClient`（rule-provider 更新、版本解析、HTTP 错误）与 `ControllerInfoFactory`。
真机 VPN 冒烟测试需要宿主工程提供配置后手动/脚本执行（见 Nudgelane 工程 README）。

## 对 mihomo 的修改

`mihomo/src/main/golang/go.mod` 用 `replace github.com/metacubex/mihomo => ./mihomo-src` 指向本仓库内的固定版本源码
`mihomo/src/main/golang/mihomo-src/`（上游 `v1.19.36`）。相对上游共有四处 Android 适配修改（并新增一个钩子声明文件）：

1. `mihomo-src/listener/sing_tun/server_android.go`（对应上游 `listener/sing_tun/server_android.go`）
   - 原因：上游在 Android 上无条件初始化 sing-tun 的 PackageManager，普通 VPN 应用无权读取 `/data/system/packages.xml`，导致 TUN 监听创建失败（`build android rules: read packages list: permission denied`）。
   - 修改：`buildAndroidRules` 直接返回 `nil`，不再初始化该 PackageManager。
2. `mihomo-src/component/process/process_linux.go`（对应上游 `component/process/process_linux.go`）+ 新增 `mihomo-src/component/process/android_uid_resolver.go`
   - 原因：Android 10+ 隐藏其它应用的 `/proc/<pid>/cmdline`，且普通应用无法使用 netlink/proc 查询 socket 属主，按 inode/UID 查找进程名必然失败。
   - 修改：新增包级钩子 `process.AndroidUidResolver`；`findProcessName` 在 Android 下仅返回 netlink/procfs 查到的 UID（作为回退路径）。
3. `mihomo-src/constant/metadata.go` + `mihomo-src/tunnel/tunnel.go` 的 `preHandleMetadata`
   - 原因：fake-ip 连接在预处理阶段会清空 `metadata.DstIP` 只保留域名，导致 `getConnectionOwnerUid` 拿不到五元组中的目标 IP（日志 `destination ip unavailable`），基于域名的连接全部无法解析 uid/包名，`PROCESS-NAME` 永不命中。
   - 修改：`Metadata` 新增 `OriginalDstIP` 字段（不参与 JSON 序列化）；fake-ip 分支清空 `DstIP` 前先保存原始 fake-ip。
4. `mihomo-src/tunnel/tunnel.go` 的 `FindProcess`
   - 原因：`findProcessName` 的入参不含目标地址，而系统 API `ConnectivityManager.getConnectionOwnerUid` 需要完整的连接五元组。
   - 修改：`FindProcess` 在非 CMFA 构建下优先调用 `process.AndroidUidResolver(protocol, srcIP, srcPort, dstIP, dstPort)`（由 MihomoKit 的 Kotlin 回调实现；fake-ip 连接使用 `OriginalDstIP`），拿到 UID 后通过 `process.FindPackageName`（`PackageManager.getPackagesForUid`）得到包名；钩子返回失败时回退到原生逻辑。

其余 mihomo 代码与 `v1.19.36` tag 一致；升级 mihomo 时需用新 tag 源码替换 `mihomo-src/` 并重新应用上述修改。

> 说明：第 2–4 项主要服务于 `PROCESS-NAME` 进程匹配规则；Nudgelane 当前使用 allowed-apps 白名单 + `find-process-mode: off`，
> 不依赖这些适配，它们作为 MihomoKit 的通用能力保留。

## 许可与 mihomo 声明

- 本模块以 GPL-3.0 许可分发，与 Nudgelane 的 GPL-3.0-or-later 兼容。
- 内嵌内核：mihomo `v1.19.36`，<https://github.com/MetaCubeX/mihomo/tree/v1.19.36>，GPL-3.0，Copyright (C) MetaCubeX and mihomo contributors。
- `libcore.aar` 由上述固定版本源码加本仓库 `mihomo-src/` 的四处修改编译；修改说明与修改后的源码见上节及对应文件。
- 分发包含本模块或 `libcore.aar` 的产物时，请附带 GPL-3.0 许可证全文与源码获取方式，并在第三方声明中保留本节信息。
