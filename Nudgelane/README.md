# Nudgelane（引鹿）Android 客户端

引鹿（Nudgelane）的 Android 客户端：基于 Kotlin + Jetpack Compose + `VpnService` + 内嵌 mihomo 内核，
支持导入**静态 Outline `ss://` 访问密钥**，并按应用名单分流：

> **名单内的应用走代理，名单外的应用全部直连。**

这是唯一的业务分流模式，不再提供“国内直连、其余走代理”的默认模式。
品牌、跨端测试向量与桌面端规划见同级仓库 [Nudgelane](../../Nudgelane/README.md)。

## 首阶段功能（当前实现）

- 导入静态 Outline 密钥：粘贴或扫码（二维码），实时校验并给出中文/英文错误提示；
  `prefix`、`plugin` 等参数会被忽略并提示；`ssconf://` 等动态密钥明确不支持。
- 只保留一条当前配置，新密钥直接替换；若 VPN 已连接，导入新密钥会断开 VPN，重新连接后生效。
- 应用列表：列出可启动应用（图标、名称、包名，可搜索），开关决定是否加入代理名单。
- 名单持久化并生成 mihomo 本地 `rule-provider`（`app-whitelist.yaml`）：
  `RULE-SET,app-whitelist,PROXY` + `MATCH,DIRECT`；已连接时通过 loopback 控制器 `PUT /providers/rules/app-whitelist`
  热重载，不重建 VPN。
- VPN 连接/断开：所有应用流量进入 TUN，由 mihomo 规则决定直连或代理；内核出站 socket 通过
  `VpnService.protect` 避免回环；前台服务 + 通知保持运行。
- 界面中英双语（默认英文 `Nudgelane`，简体中文“引鹿”），文案全部在 `strings.xml` 资源中；跟随系统深浅色。
- 失败提示（某应用直连失败 → 询问是否加入名单）**尚未实现**，见下方“后续计划”。

## 工程结构

```
Nudgelane/                          # 主 App 工程（本目录）
├── settings.gradle.kts             # :app :core + 引用 ../MihomoKit/mihomo、../QrScanKit/qrscan
├── build.gradle.kts
├── gradle/libs.versions.toml
├── core/                           # 纯 Kotlin/JVM 库（无 Android 依赖）
│   └── src/main/kotlin/org/caojun/nudgelane/core/
│       ├── outline/                # 静态 ss:// 解析
│       └── config/                 # mihomo YAML 与 rule-provider 生成
└── app/                            # Android App（applicationId = org.caojun.nudgelane）
    └── src/main/kotlin/org/caojun/nudgelane/
        ├── data/                   # Keystore 加密存储、配置与名单仓库
        ├── ui/                     # 首页 / 导入 / 应用 / 设置
        └── AppViewModel.kt
```

依赖：

```
app ──▶ core（纯 Kotlin：ss:// 解析、YAML/规则生成）
  ├──▶ MihomoKit/mihomo（VpnService + mihomo 内核，参见 ../../MihomoKit/README.md）
  └──▶ QrScanKit/qrscan（扫码，参见 ../../QrScanKit/README.md）
```

- `MihomoKit/mihomo` 模块清单自带 VPN/前台服务/网络权限与 `VpnService` 声明，`QrScanKit/qrscan` 自带 `CAMERA` 权限；
  `app` 清单只保留应用自身组件与 `QUERY_ALL_PACKAGES`（用于列出可启动应用）。
- `MihomoKit/mihomo/libs/libcore.aar` 不入库，首次构建前按 `MihomoKit/README.md` 执行
  `MihomoKit/tools/build-mihomo-aar.sh` 生成。

## 构建与安装

### 环境

- macOS/Linux/Windows + Android SDK（`compileSdk 37`、`targetSdk 36`、`minSdk 26`，即 Android 8.0+）
- JDK 17+（macOS 可用 Android Studio 自带 JBR，`install.py` 会自动定位）
- 已按下文“核心逻辑与测试”说明准备共享测试向量目录（仅运行 `core` 单测时需要）

### 签名

与其他 AndroidProjects 工程一致，debug/release 都用 `AndroidProjects/keystore/shared.p12`（别名 `shared`）签名，
证书与 `keystore/keystore.properties` 已 gitignore、不入库；缺少它们时 `app/build.gradle.kts` 会回退到
`../keystore/shared.p12` 的默认占位配置（真实构建请确保本机存在该文件）。

### 命令

```bash
cd AndroidProjects/Nudgelane
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"

# 单测（纯 JVM）
./gradlew :core:test

# 构建 APK（debug 使用共享证书签名）
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease

# 安装到已连接设备（也可在 AndroidProjects 根目录的会话里用 /install）
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

工作区脚本 `python3 ~/.config/opencode/tools/install.py Nudgelane [release] [clean]` 同样可用。

### 核心逻辑与共享测试向量

`core` 的单元测试直接读取同级 Nudgelane 仓库的 `shared/vectors`：

- 默认路径：相对本工程根目录 `../../Nudgelane/shared`（即 `GitHub/Nudgelane/shared`）
- 覆盖方式：`./gradlew :core:test -Pnudgelane.shared.dir=/abs/path/to/shared`，
  或在 `Nudgelane/local.properties` 写 `nudgelane.shared.dir=/abs/path/to/shared`。

当前测试覆盖：`OutlineVectorsTest`（`shared/vectors/outline/v1.json`）、`RuleVectorsTest`（`shared/vectors/rules/whitelist.json`）、
`MihomoConfigBuilderTest`（确认生成配置只有白名单规则、无 `GEOIP`/`MATCH,PROXY`）。

## 调试与自动化

debug 构建支持通过 Intent extra 注入 `ss://` 密钥（release 不生效），便于脚本化测试：

```bash
adb shell "am start -n org.caojun.nudgelane/.MainActivity \
  --es org.caojun.nudgelane.debug.SS_KEY 'ss://...'"
```

连接后应用会把配置写到 `files/mihomo/config.yaml`（含随机 loopback 控制器端口与一次性 secret）与
`files/mihomo/app-whitelist.yaml`；debug 包可用 `adb shell run-as org.caojun.nudgelane cat files/mihomo/config.yaml`
读取，再通过 `adb forward` 访问 mihomo 控制器的 `/version`、`/rules`、`/connections` 做验证。
内核 warning/error 日志会以 `MihomoKit` tag 输出到 logcat。

## 已知限制与后续计划

- **仅支持静态 `ss://`**：不支持 `ssconf://`、`ssd://`、订阅链接或 Clash YAML 导入。
- 只支持单个当前配置，无多配置切换。
- 应用列表只列可启动应用（launcher activity）。
- 名单热更新依赖 mihomo 本地 rule-provider 的 `PUT /providers/rules/{name}`；若失败会提示重新连接 VPN 后生效。
- 第二阶段：失败提示（规划中）——基于控制器 `/connections` + `/logs` 收集“被规则判为直连但连接失败”的连接，
  过滤内网/国内/噪声并按应用聚合，通知中提供“加入代理名单 / 忽略此应用 / 本次忽略”；仅提示不自动修改。
  内核对 DNS/连接级失败可感知，但无法感知“连接成功、应用层被拒/被墙”的情况，届时会在文档中说明。
- 发布签名、自动更新、开机自启、二维码分享等不在首阶段范围内。

## 许可

- 本工程与 Nudgelane 仓库整体以 GNU GPL v3.0 or later 授权。
- 内嵌 mihomo 内核（GPL-3.0）版本与源码信息见 `MihomoKit/README.md` 与 Nudgelane 仓库的 `THIRD_PARTY_NOTICES.md`。
- 扫码依赖 `zxing-android-embedded`（Apache-2.0）。
