# Nudgelane（引鹿）Android 客户端

引鹿（Nudgelane）的 Android 客户端：基于 Kotlin + Jetpack Compose + `VpnService` + 内嵌 mihomo 内核，
支持导入**静态 Outline `ss://` 访问密钥**，并按应用名单分流：

> **名单内的应用走代理，名单外的应用和 Nudgelane 自身全部直连。**

分流由系统 `VpnService` 的 allowed-apps 完成：只有名单内应用进入 VPN，内核规则只有 `MATCH,PROXY`；
名单外应用与 Nudgelane 自身不经过 VPN，由系统直接放行。
设备若安装了 Google 套件，**Google Play 商店、Google Play 服务与 Google 服务框架始终固定加入名单且不可取消**，
以保证 Google Play 商店能正常工作。

品牌与桌面端规划见同级仓库 [Nudgelane](../../Nudgelane/README.md)。

## 当前功能

- 导入静态 Outline 密钥：粘贴或扫码（二维码），实时校验并给出中文/英文错误提示；
  `prefix`、`plugin` 等参数会被忽略并提示；`ssconf://` 等动态密钥明确不支持。
- 只保留一条当前配置，新密钥直接替换；若 VPN 已连接，导入新密钥会断开 VPN，重新连接后生效。
- 应用列表：列出可启动应用（图标、名称、包名，可搜索），开关决定是否加入代理名单；
  已安装的 Google Play 商店、Google Play 服务、Google 服务框架固定置顶显示并上锁（Play 服务与服务框架即使没有桌面图标也会补入列表），不能取消；
  未安装这些组件的设备不受影响。
- 名单持久化；名单为空时不允许连接（设备装有固定 Google 组件时名单不会为空）。
- VPN 连接/断开：
  - 连接时把名单内应用加入 `VpnService.Builder.addAllowedApplication`，只有这些应用进入 TUN，
    由 mihomo 以 `MATCH,PROXY` 全部代理；
  - 名单外应用和 Nudgelane 自身不进入 VPN，直接使用系统网络；
  - 连接中修改名单会短暂防抖后自动重建 VPN 生效；清空名单会自动断开；
  - 内核出站 socket 通过 `VpnService.protect` 绕过 VPN，避免回环；
  - 至少成功加入一个已安装应用才会建立 VPN；若名单里的应用全部已卸载，则连接失败，不会退化为全局 VPN；
  - 前台服务 + 通知保持运行。
- 界面中英双语（默认英文 `Nudgelane`，简体中文“引鹿”），文案全部在 `strings.xml` 资源中；跟随系统深浅色。

不提供“国内直连、其余走代理”的默认分流，也不提供直连失败提示：名单外应用不经过内核，内核无法感知其连接失败。

## 工程结构

```
Nudgelane/                          # 主 App 工程（本目录）
├── settings.gradle.kts             # :app :core + 引用 ../MihomoKit/mihomo、../QrScanKit/qrscan
├── build.gradle.kts
├── gradle/libs.versions.toml
├── core/                           # 纯 Kotlin/JVM 库（无 Android 依赖）
│   └── src/
│       ├── main/kotlin/org/caojun/nudgelane/core/
│       │   ├── outline/            # 静态 ss:// 解析
│       │   └── config/             # mihomo YAML 生成（MihomoConfigBuilder）
│       └── test/kotlin/org/caojun/nudgelane/core/
│           ├── OutlineKeyParserTest.kt
│           └── MihomoConfigBuilderTest.kt
└── app/                            # Android App（applicationId = org.caojun.nudgelane）
    └── src/main/kotlin/org/caojun/nudgelane/
        ├── data/                   # Keystore 加密存储、配置与名单仓库
        ├── ui/                     # 首页 / 导入 / 应用 / 设置
        └── AppViewModel.kt
```

依赖：

```
app ──▶ core（纯 Kotlin：ss:// 解析、YAML 生成）
  ├──▶ MihomoKit/mihomo（VpnService + mihomo 内核，参见 ../MihomoKit/README.md）
  └──▶ QrScanKit/qrscan（扫码，参见 ../QrScanKit/README.md）
```

- `MihomoKit/mihomo` 模块清单自带 VPN/前台服务/网络权限与 `VpnService` 声明，`QrScanKit/qrscan` 自带 `CAMERA` 权限；
  `app` 清单只保留应用自身组件与 `QUERY_ALL_PACKAGES`（用于列出可启动应用）。
- `MihomoKit/mihomo/libs/libcore.aar` 不入库，首次构建前按 `MihomoKit/README.md` 执行
  `MihomoKit/tools/build-mihomo-aar.sh` 生成。

## 构建与安装

### 环境

- macOS/Linux/Windows + Android SDK（`compileSdk 37`、`targetSdk 36`、`minSdk 26`，即 Android 8.0+）
- JDK 17+（macOS 可用 Android Studio 自带 JBR，`install.py` 会自动定位）

### 签名

与其他 AndroidProjects 工程一致，debug/release 都用 `AndroidProjects/keystore/shared.p12`（别名 `shared`）签名，
证书与 `keystore/keystore.properties` 已 gitignore、不入库；缺少它们时 `app/build.gradle.kts` 会回退到
`../keystore/shared.p12` 的默认占位配置（真实构建请确保本机存在该文件）。

### 命令

```bash
cd AndroidProjects/Nudgelane
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"

# 单测（纯 JVM，自包含，不依赖其它仓库）
./gradlew :core:test

# 构建 APK（debug 使用共享证书签名）
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease

# 安装到已连接设备（也可在 AndroidProjects 根目录的会话里用 /install）
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

工作区脚本 `python3 ~/.config/opencode/tools/install.py Nudgelane [release] [clean]` 同样可用。

### 核心逻辑与测试

`./gradlew :core:test` 运行 `core/src/test` 下的纯 JVM 单测，测试样例内联在测试代码里，不依赖其它仓库：

- `OutlineKeyParserTest`：静态 `ss://` 各类格式、参数提示与错误分类；
- `MihomoConfigBuilderTest`：确认生成的 mihomo 配置只有白名单规则 `MATCH,PROXY`，
  无 `GEOIP` / `MATCH,DIRECT` / `RULE-SET` / `PROCESS-NAME` / `interface-name`。

## 调试与自动化

debug 构建支持通过 Intent extra 注入 `ss://` 密钥（release 不生效），便于脚本化测试：

```bash
adb shell "am start -n org.caojun.nudgelane/.MainActivity \
  --es org.caojun.nudgelane.debug.SS_KEY 'ss://...'"
```

连接后应用会把生成的配置写到 `files/mihomo/config.yaml`（含随机 loopback 控制器端口与一次性 secret）；
debug 包可用 `adb shell run-as org.caojun.nudgelane cat files/mihomo/config.yaml` 读取，
再通过 `adb forward` 访问 mihomo 控制器的 `/version`、`/rules`、`/connections` 做验证。
启动失败时的错误信息会包含内核最近日志，显示在首页的连接失败详情中。

## 已知限制与后续计划

- **仅支持静态 `ss://`**：不支持 `ssconf://`、`ssd://`、订阅链接或 Clash YAML 导入。
- 只支持单个当前配置，无多配置切换。
- 应用列表列出可启动应用，并补入已安装的固定 Google 组件；其他没有桌面图标的后台应用暂不可选。
- 名单通过系统 allowed-apps 实现，修改名单需要重建 VPN（连接中修改会自动重建，会有短暂断开）；
  名单为空时不能连接，全部名单应用未安装时会拒绝建立 VPN。
- 不提供直连失败提示，也不提供默认分流；如果以后需要，需要先改为“所有应用进入内核 + 按规则分流”的架构。
- 发布签名、自动更新、开机自启、二维码分享等不在当前范围内。

## 许可

- 本工程与 Nudgelane 仓库整体以 GNU GPL v3.0 or later 授权。
- 内嵌 mihomo 内核（GPL-3.0）版本与源码信息见 `MihomoKit/README.md` 与 Nudgelane 仓库的 `THIRD_PARTY_NOTICES.md`。
- 扫码依赖 `zxing-android-embedded`（Apache-2.0）。
