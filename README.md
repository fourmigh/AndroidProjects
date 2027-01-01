# AndroidProjects

Android 工作区仓库，核心思路：把本地 AI 能力（OCR、翻译、LLM）从业务 App 中拆出，
做成三个**独立安装、内嵌模型**的 provider App；业务 App 只保留逻辑，通过 AIDL 跨进程调用。
这样主 APK 体积从 ~893 MB 降到 ~20 MB，且各能力可独立更新、按需安装。

## 一趟网页版（免安装，点开即用）

[YiTang](YiTang/README.md) 的 lite 版另做了纯网页版，最终只分发单个 `YiTang/web/index.html`（约 1.3 MB，JS/CSS 全部内联，无外部脚本/样式请求）：
地铁/公交 0 换乘与少换乘方案生成、首末段骑行替换、高德静态地图底图 + Canvas 路线叠加、本地结果缓存、长按卡片生成分享图，规划算法直接复用 `shared` 的 Kotlin/JS 产物。

**不内置任何高德 Key**：首次打开是 Key 门禁页，写明申请步骤并带可点击的直达链接；填自己的高德「Web服务」Key 校验通过后保存在本机浏览器，之后直接进首页。同一份 HTML 发给别人，各自填各自的 Key、消耗各自的配额。

- 在线直接打开（需仓库 `main` 已推送）：<https://raw.githack.com/fourmigh/AndroidProjects/main/YiTang/web/index.html>
- 本地 / 已克隆：直接打开 [YiTang/web/index.html](YiTang/web/index.html)，或拷走这个单文件分发
- 功能介绍、Key 申请与限制：见 [YiTang/README.md](YiTang/README.md) 的「网页版（单 HTML，免安装）」

## 术语与核心概念

- **provider 工程**：自带模型和推理引擎的独立 Android App，自身不面向普通用户，
  它的职责是「装在本机、后台待命，别人来请求就去干活」。它把能力通过 AIDL Service 暴露出去，
  Service 由自定义权限（`*.permission.USE_SERVICE`，`protectionLevel="normal"`）保护，
  客户端声明该权限后即可绑定。
- **client（客户端）工程**：面向用户的业务 App，不携带模型，体积小；
  运行时通过 bind 到 provider 的 Service 来「借用」能力，类似客户端调 API。
- **api 模块**：provider 与 client 之间的契约（AIDL 接口 + 回调 + 异常 + 权限声明）。
  client 通过 `projectDir` 直接引用 provider 的 `api` 模块，无需把整个 provider 工程拉进自己的 Gradle 构建。

```
ShotOCR / AutoOcrTask（client，业务 App）
        │  bind AIDL Service（受自定义权限 *.permission.USE_SERVICE 保护）
        ▼
OnDeviceOcr / OnDeviceTranslate / OnDeviceLlm（provider，模型与推理，独立 APK）
```

> 「provider / client」这组词是服务提供方 / 调用方的一般叫法，
> 与 Android SDK 的 `ContentProvider` 类无关。

## 目录总览

| 目录 | 角色 | 说明 |
|---|---|---|
| `OnDeviceOcr/` | provider | 图片 → 文本行 + 像素坐标（RapidOCR PP-OCRv4，~16 MB 模型，APK 62 MB） |
| `OnDeviceTranslate/` | provider | 文本 → 文本，中英双向（~488 MB 模型，APK 526 MB） |
| `OnDeviceTranslateHub/` | provider | 模型商店 + 多语种翻译：APK 19 MB，模型按需下载（GGUF，PLaMo 3 / Hy-MT2 / Index-Translate） |
| `OnDeviceLlm/` | provider | system + user → 文本（Qwen3-0.6B int4，~347 MB 模型，APK 353 MB） |
| `ShotOCR/` | client | 截图记账主 App（多模块：app、accounting、classification、database、llm-parser、shizuku 等，APK 20 MB） |
| `AutoOcrTask/` | client | 自动化任务（app 单模块，APK 12 MB） |
| `KuaishouCheckIn/` | 独立 App | 快手极速版“连续打卡白拿好礼”自动打卡：Shizuku 执行点击/返回/上滑，UI 树 + OnDeviceOcr 识别任务卡与倒计时；只执行免费看视频/看广告任务，视频倒计时停滞自动上滑下一个，广告跳直播间退出后重试；详见其 [README.md](KuaishouCheckIn/README.md) |
| `WalletLoginDemo/` | 独立 Demo | Google Wallet 动态二维码 / NFC HCE 碰一碰替代登录，含 Node 后端；详见其 [README.md](WalletLoginDemo/README.md) |
| `HowManyHanzi/` | 独立 App | 汉字识字量自测（Kotlin + Compose，完全离线；内置 8105 字资料、6866 字笔顺字模，含写字动画与写信彩蛋）；详见其 [README.md](HowManyHanzi/README.md) |
| `QuotaMonitor/` | 独立 App | 套餐限额监控（Kotlin + Compose；内置 WebView 复用登录态，配置驱动 + 自动识别向导，无需改代码即可新增 AI 套餐额度查询；原生仪表盘展示）；详见其 [README.md](QuotaMonitor/README.md) |
| `WebFilm/` | 独立 App | 影视浏览器：茶杯狐影视站原生客户端（Kotlin + Compose；HTTP 解析站点 HTML，原生展示栏目、搜索、详情与选集，不再使用 WebView；底部栏目可勾选 / 排序 / 调透明度；搜索首页、观看历史本地隐藏、详情页选集进度与「上次看到」、系列电影自动整合、打开即下载 / 只播本地、下载优先级与移动网络开关、视频缓存、Media3 播放）；详见其 [README.md](WebFilm/README.md) |
| `MovieDb/` | 数据模块 | 系列电影识别：TMDb 合集查询 + 本地缓存（`api.tmdb.org` 国内可直连）；WebFilm 用它判断电影属于哪个系列；详见其 [README.md](MovieDb/README.md) |
| `ComposeWidgets/` | 控件库 | 工作区级 Compose 控件：`theme`（统一配色）、`segmented`（N 选一分段选择器）、`bottom-nav`（图标 + 文字底部导航）、`multi-progress`（多段进度条）。新项目应优先复用，缺的通用控件在这里新增 |
| `PlayerKit/` | 播放器库 | 独立播放器工程；`:player` 模块提供 Media3 播放（唯一内置播放器）、播放器设置、观看历史（含跨端合并快照/墓碑）、视频缓存与离线下载 |
| `Nudgelane/` | 独立 App | 引鹿（Nudgelane）Android 客户端：导入静态 Outline `ss://` 密钥，按应用白名单分流（系统 `VpnService` allowed-apps 只让名单内应用进入 VPN 并全部走代理，名单外应用与自身直连；连接中改动名单会自动重建 VPN；已安装的 Google Play 商店 / Google Play 服务 / Google 服务框架固定加入且不可取消），`VpnService` + 内嵌 mihomo 内核，前台通知，中英双语；含纯 Kotlin `core` 模块（解析/YAML 生成，自包含单测）；详见其 [README.md](Nudgelane/README.md) |
| `MihomoKit/` | 代理内核库 | 工作区级 mihomo + `VpnService` 封装：固定版本 `v1.19.36` 源码 + 四处 Android 适配修改，gomobile 编译 AAR（不入库，脚本生成），权限与 Service 声明在 `:mihomo` 模块清单内，自带单测；被 Nudgelane 引用；详见其 [README.md](MihomoKit/README.md) |
| `QrScanKit/` | 扫码库 | 工作区级二维码扫码库（`:qrscan`）：内嵌 ZXing（不依赖 GMS），Compose 扫码启动器，`CAMERA` 权限在模块清单内，自带单测；被 Nudgelane 引用；详见其 [README.md](QrScanKit/README.md) |
| `LanLink/` | 通讯模块 | 局域网加密通道：NSD/Bonjour 发现、数字比对（SAS）配对、长期公钥固定、ECDH + AES-256-GCM 路由收发；负载对模块不透明，与 [`MacProjects/LanLink`](../MacProjects/LanLink/README.md) 线协议一致；WebFilm 用它同步观看历史；详见其 [README.md](LanLink/README.md) |
| `ShizukuKit/` | 提权库 | 工作区级 Shizuku 公共层：`shizuku`（状态/权限网关 + `ShizukuLauncher` + UserService 宿主）、`shizuku-automation`（dump / 截图 / tap / swipe / 前台包名）、`shizuku-return`（`ShizukuReturnHost`：启动 Shizuku 后自动返回）、`waiting-overlay`（Android 15+ 后台启动豁免用的轻量悬浮窗）；被 ShotOCR / AutoOcrTask / ShizukuLedger / QuickSettings 引用，详见其 [README.md](ShizukuKit/README.md) |
| `QuickSettings/` | 独立 App | 快捷设置：无线调试一键开关（Shizuku 一次性授权 `WRITE_SECURE_SETTINGS`，之后不依赖 Shizuku）、mDNS 显示 `adb connect` 端口与配对命令、30+ 常用设置项搜索直达 + 系统搜索兜底；详见其 [README.md](QuickSettings/README.md) |
| `YiTang/` | 独立 App + 网页版 | 一趟：同城混合出行规划（地铁/公交 + 首末段骑行；高德开放平台 API 实算，生成多套方案并按总时长升序全量展示；Android 分 `full`/`lite` 两个 flavor，lite 用静态地图底图 + Canvas 叠加；另有免安装单文件网页版 [web/index.html](YiTang/web/index.html)，首次打开填自己的高德 Web 服务 Key）；详见其 [README.md](YiTang/README.md) |
| `keystore/` | 签名资产 | `shared.p12` + `keystore.properties`，各 App 共用同一证书（便于 debug / release 互相覆盖升级）；已 gitignore，不要提交 |
| `download-models.bat` | 脚本 | `download-models <工程名>`：按工程内 `.url` 文件下载模型到对应位置，已存在则跳过，支持断点续传；`HF_MIRROR` 可指定 HuggingFace 镜像 |
| `download-models.sh` | 脚本 | `download-models.bat` 的 macOS 对应版本：同样扫描 `.url` 文件（排除 `build` 目录）、跳过已有文件、断点续传；`HF_MIRROR=https://hf-mirror.com` 可走国内镜像 |
| `start-backend.bat` | 脚本 | `start-backend <工程名> [port:xxx]`：启动工程内的后端服务（现在用于 WalletLoginDemo） |
| `ON_DEVICE_AI.md` | 文档 | 拆分架构的详细说明：签名、权限、API 契约、运行时行为、构建与测试 |
| `ON_DEVICE_TRANSLATE_HUB.md` | 文档 | OnDeviceTranslateHub 的实施文档：模型按需下载、多语种翻译 provider |

每个 provider 工程结构固定：

```
OnDeviceXxx/
├── app/      # Application 模块：AIDL Service 实现 + Compose 设置/自测界面
├── engine/   # 模型与推理代码（内部实现，不对外暴露）
├── api/      # AIDL 契约 + 客户端封装 + USE_SERVICE 权限声明
└── gradle/   # 独立的 libs.versions.toml
```

> `OnDeviceTranslateHub` 是例外：它按 `api / engine-core / engine-llama / app / tools` 组织，
> 模型不入 APK，由用户在 App 内按需下载；与 `OnDeviceTranslate` 实现同一翻译契约，由客户端 Router 选择。

## 共享 Compose 控件（ComposeWidgets）

新项目、新页面优先从这里复用控件，**不要在业务工程里复制粘贴控件代码**。当前已有：

| 模块 | 控件 / API | 用途 |
|---|---|---|
| `:widgets-theme`（`ComposeWidgets/theme`） | `WidgetTheme`、`WidgetColors`、`LocalWidgetColors` | 统一配色，默认跟随宿主 `MaterialTheme`，可显式覆盖 |
| `:widgets-segmented-material3`（`ComposeWidgets/segmented/material3`） | `SegmentedControl<T>` | Material3 分段按钮风格（ShotOCR、AutoOcrTask 在用） |
| `:widgets-segmented-widgettheme`（`ComposeWidgets/segmented/widgettheme`） | `SegmentedControl<T>` | WidgetTheme 胶囊分段选择器（WebFilm、PlayerKit 在用） |
| `:widgets-bottom-nav`（`ComposeWidgets/bottom-nav`） | `BottomNavBar<T>`、`BottomNavItem<T>` | 图标 + 文字底部导航，含选中指示器与导航栏 insets 处理（WebFilm 在用） |

接入方式（宿主 `settings.gradle.kts` 用 `projectDir` 引用，只 include 用到的模块）：

```kotlin
include(":widgets-theme")
project(":widgets-theme").projectDir = file("../ComposeWidgets/theme")
include(":widgets-segmented-common")
project(":widgets-segmented-common").projectDir = file("../ComposeWidgets/segmented/common")
include(":widgets-segmented-material3")
project(":widgets-segmented-material3").projectDir = file("../ComposeWidgets/segmented/material3")
include(":widgets-segmented-widgettheme")
project(":widgets-segmented-widgettheme").projectDir = file("../ComposeWidgets/segmented/widgettheme")
```

缺少通用控件时，在 `ComposeWidgets/` 下**新增模块**（依赖 `:widgets-theme`，颜色只取 `LocalWidgetColors`），
并同步更新 `ComposeWidgets/README.md` 的控件清单。详见 [ComposeWidgets/README.md](ComposeWidgets/README.md)。

## 快速开始

1. **下载模型**（模型不进 git）：

   ```powershell
   .\download-models.bat OnDeviceOcr
   .\download-models.bat OnDeviceTranslate
   .\download-models.bat OnDeviceLlm
   ```

   macOS：

   ```bash
   HF_MIRROR=https://hf-mirror.com ./download-models.sh OnDeviceOcr
   HF_MIRROR=https://hf-mirror.com ./download-models.sh OnDeviceLlm
   ```

2. **按顺序安装**（三个 provider 必须先装，client 才能绑定）：

   安装 [opencode-toolkit](https://github.com/fourmigh/opencode-toolkit) 后，在 OpenCode 里用 `/install`：

   ```text
   /install OnDeviceOcr
   /install OnDeviceTranslate
   /install OnDeviceTranslateHub release
   /install OnDeviceLlm
   /install ShotOCR
   /install AutoOcrTask
   /install HowManyHanzi
   /install QuotaMonitor
   /install WebFilm
   /install QuickSettings
   /install YiTang
   ```

   在某个项目的 OpenCode 会话里可以直接写 `/install`（或 `/install release` / `/install lite release clean`），不用写项目名。脚本会自动定位 Android Studio JDK、Android SDK 和 adb，支持 flavor、`release` / `clean`、无线设备 mDNS 重连、多设备选择（`--device <序列号>` 或 `ADB_SERIAL`），macOS / Windows 通用。终端也可以直接运行：

   ```powershell
   # macOS
   python3 ~/.config/opencode/tools/install.py OnDeviceOcr release
   # Windows
   python "%USERPROFILE%\.config\opencode\tools\install.py" OnDeviceOcr release
   ```

3. **独立构建**（每个工程是独立 Gradle 构建）：

   ```powershell
   cd OnDeviceOcr;       .\gradlew.bat assembleDebug
   cd ShotOCR;           .\gradlew.bat :app:assembleDebug
   ```

## 一键提交推送（`/ship`）

开发并测试完一个或几个功能后，在 OpenCode 里输入：

```text
/ship 完成的功能说明
```

AI 会审查 diff、按仓库提交风格生成中文提交信息，再调用 [opencode-toolkit](https://github.com/fourmigh/opencode-toolkit) 的 `ship.py` 完成：检查 → 提交 → 推送。首次使用需先安装工具集（macOS / Windows 通用）：

```bash
git clone https://github.com/fourmigh/opencode-toolkit.git
cd opencode-toolkit && python3 install.py   # Windows: python install.py
```

本仓库的 `.ship/check.py` 是提交前的单测门槛，规则：

- 改到某模块下的文件 → 只跑该模块单测（`:模块:test`；Kotlin Multiplatform 用 `:模块:allTests`），跳过没有 `src/test` 的模块
- 改到工程级 Gradle 配置（`settings.gradle.kts`、`build.gradle.kts`、`gradle/libs.versions.toml` 等）→ 跑该工程所有有单测的模块
- 共享模块（`ShotOCR/accounting`、`ShizukuKit/*` 等被多个工程引用）只在模块所属工程里跑一次
- 自动查找 JDK（`JAVA_HOME` → Android Studio 自带 JBR → PATH）；macOS 用 `bash ./gradlew`，Windows 用 `gradlew.bat`
- 单测失败则中止提交，工作区保持原样

预览将跑哪些单测（不真正执行）：

```bash
SHIP_DRY_RUN=1 python3 .ship/check.py ShotOCR/llm-parser/src/main/java/xxx.kt
```

不改代码、只用终端提交也可以：

```bash
python3 ~/.config/opencode/tools/ship.py -m "提交信息"
python3 ~/.config/opencode/tools/ship.py --dry-run -m "提交信息"
```

说明见 `opencode-toolkit` 仓库的 README；提交信息请沿用本仓库习惯（中文概括功能点，必要时括注「待真机验证」）。

## 一键构建安装（`/install`）

开发完想在真机上运行，在 OpenCode 的项目会话里输入：

```text
/install                 # 当前项目 debug 构建 + 安装 + 启动
/install release         # release 构建
/install lite            # 指定 flavor（如 YiTang）
/install release clean   # 先 clean 再 release
/install --dry-run       # 只预览将执行的 Gradle / adb 步骤
```

构建安装引擎来自 [opencode-toolkit](https://github.com/fourmigh/opencode-toolkit) 的 `tools/install.py`（通用规则与选项见其 README）：项目里 `hooks/pre-build.sh`（Windows 为 `hooks/pre-build.bat`）会在构建前自动执行；构建完成后会复查设备在线并启动应用，`--no-launch` 可跳过启动。旧的 `install.sh` / `install.bat` 已删除，统一使用该工具。

## 给 AI 助手的提示

在这个工作区做开发时，请遵守以下约定：

- **结构约定**：provider 工程固定为 `app/ engine/ api/ gradle/` 四个模块。
  新增 provider 时按同样结构创建，`engine/` 代码不要被 `api/` 之外的任何模块引用。
- **改契约要两侧同步**：改 `api/` 下的 AIDL 接口时，`app/`（Service 实现）和
  调用它的 client 侧（`OcrClient` / `TranslateClient` / `LlmClient` 封装）都要同步更新；
  `API_VERSION` 递增，并保持 `MIN_SUPPORTED_API_VERSION` 兼容策略。
- **统一证书签名**：所有 App（provider 与 client）都用 `keystore/shared.p12`
  （alias `shared`，配置在 `keystore/keystore.properties`)签名，debug 与 release 都指向它，
  这样 debug / release 包可以互相覆盖升级。绑定服务不再要求同证书
  （USE_SERVICE 权限是 `normal` 级），但签名仍必须与 keystore 保持统一。
- **模型是外置的**：provider 里模型文件不入库，通过 `.url` 清单下载，
  不要把模型文件提交到 git，也不要在代码里写死模型缓存路径之外的模型期望。
- **各工程独立构建**：跨工程改动时，每个工程的 `gradle/libs.versions.toml` 是独立的，
  依赖与版本号不会自动同步，需要单独检查。
- **共用控件走 ComposeWidgets**：新项目/新页面的通用控件优先复用 `ComposeWidgets` 现有模块；
  缺少的控件在 `ComposeWidgets/` 新增模块（依赖 `:widgets-theme`，颜色只取 `LocalWidgetColors`），
  不要复制控件代码或硬编码颜色。修改公共控件 API 时检查使用方（WebFilm、PlayerKit），
  并同步更新 `ComposeWidgets/README.md` 的控件清单。
- **Shizuku 能力走 ShizukuKit**：`ShizukuKit/` 提供 `shizuku` / `shizuku-automation` / `shizuku-return`
  三个公共模块，业务工程通过 `projectDir` 引用，不要复制 Shizuku 网关或 UserService 封装；
  新增能力优先加在该工程，并同步各模块 README。
- **离线数据是生成物**：`HowManyHanzi` 的 `app/src/main/assets/strokes/`、`assets/data/`
  由 `tools/` 下的 Node 脚本从小程序源码和 `hanzi-writer-data` 生成，不进 git；
  改字库或笔顺逻辑时重跑脚本，不要手改生成文件。
- **APK 只带 arm64-v8a**：x86 模拟器上无法运行这些 App。

## 相关文档

- [ON_DEVICE_AI.md](ON_DEVICE_AI.md) — 拆分架构详细说明（签名、权限、API 契约、运行时行为、构建与测试）
- [ON_DEVICE_TRANSLATE_HUB.md](ON_DEVICE_TRANSLATE_HUB.md) — 多语种翻译 provider：模型按需下载与实施细节
- [WalletLoginDemo/README.md](WalletLoginDemo/README.md) — Wallet / NFC 登录 Demo 的架构与运行方式
- [HowManyHanzi/README.md](HowManyHanzi/README.md) — 汉字识字量自测 App 的功能、离线数据管线与构建方式
- [WebFilm/README.md](WebFilm/README.md) — 茶杯狐原生客户端的功能、站点适配与构建方式
- [ComposeWidgets/README.md](ComposeWidgets/README.md) — 独立 Compose 控件工程与配色约定
- [YiTang/README.md](YiTang/README.md) — 一趟：混合出行方案设计、Key 申请步骤、full/lite 构建与网页版说明；单文件网页版 [YiTang/web/index.html](YiTang/web/index.html)
- [PlayerKit/README.md](PlayerKit/README.md) — 独立播放器工程：Media3、播放器设置、观看历史
