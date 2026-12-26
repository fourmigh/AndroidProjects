# 一趟 YiTang

> 同城混合出行规划 App：**地铁/公交 + 首末段骑行**，一次查询列出多套方案，**按总时长升序全量展示**，由你自己挑。
>
> 高德开放平台只提供「单模式」算路接口（驾车 / 公交 / 步行 / 骑行各算各的），
> 没有现成的「地铁+骑行」联合算路接口，所以本项目的**核心价值在自己拼方案**：

```
transit(O, D)                     高德公交算路，自带首末段步行
  ├─ 首段步行 O → 上车站   ──替换──► ride(O, 地铁站出入口)
  ├─ 末段步行 下车站 → D   ──替换──► ride(地铁站出入口, D)
  ├─ 首末打车段           ──替换──► ride（替换后仍含打车的整条丢弃）
  └─ 生成变体 → 按等效时间评分 → 去重 → 按总时长升序全量列出
```

| 阶段 | 状态 |
|---|---|
| 1. 高德 Key 申请与配置自检 | ✅ 两个 Key 已申请并实测通过，字段结构见第六节 |
| 2. Web API 客户端 + 公交/骑行响应解析 | ✅ 解析层测试全绿，字段结构见第六节 |
| 3. 混合方案生成、替换规则、评分、去重 | ✅ app 两个 flavor 各 252 个测试（含 17 个真实网络集成测试）+ shared 跨平台测试 16(JVM)/18(JS) |
| 4. 起终点选择 / 方案列表 / 地图分段渲染 / 骑行参数 | ✅ 已完成，见「阶段 4」 |
| 5. 分段导航（骑行步行轻量导航 + 地铁乘车引导） | ⬜ 下一步 |

技术栈：Kotlin + Compose，版本与工作区 `QuotaMonitor` 对齐
（AGP 9.4.1 / Kotlin 2.2.10 / compileSdk 37 / minSdk 26 / Compose BOM 2026.09），
共享层抽到 KMP 模块 `shared/`（Android/JVM + Kotlin/JS 目标，含纯算法、解析器、缓存编解码与 suspend 网络编排），
通用控件复用工作区 `ComposeWidgets`（`:widgets-segmented-widgettheme` 等），
签名复用 `keystore/shared.p12`，只打包 `arm64-v8a`。

- `shared/` 使用 `com.android.kotlin.multiplatform.library` + `org.jetbrains.kotlin.multiplatform`；
  `commonMain` 包含 `org.caojun.yitang.domain`（模型、`MixedRoutePlanner`、`Scorer`、`RideSettings`/`CacheSettings`、`PlanCache`）
  与 `org.caojun.yitang.data`（`Json`、`Geo`、各 Parser、`PlanCacheCodec`、`AmapApi`、`AmapRouteDataSource`、`PlanJson`）；
  网络统一改为 `suspend`，JSON 使用 `kotlinx-serialization-json 1.8.1`；
- `androidMain` / `jvmMain` 的 `AmapHttpTransport` 用 `HttpURLConnection`（`Dispatchers.IO`），
  `jsMain` 的 `setHttpTransport` 注入 `url => Promise<string>`，并导出 `@JsExport` 门面；
- `app` 通过 Gradle product flavor 提供两个变体（同一包名 `org.caojun.yitang`，可互相覆盖安装）：
  - `full`：保留高德 Android SDK（地图 / 定位 / 搜索），`src/full` 放 `AmapLocationProvider`、`RouteMapView`、`MapSection`、`AmapSdkBridge` 和 manifest 的 Android Key meta-data；
  - `lite`：不依赖 `com.amap.api:3dmap-location-search`，只需要 Web 服务 Key；`src/lite` 用高德静态地图 Web API 做底图 + Compose Canvas 按 Web 墨卡托投影叠加路线（底图失败/无 Key 时回退纯自绘示意图，图片有内存 + 磁盘缓存）、用系统 `LocationManager` 定位（WGS-84→GCJ-02 后调高德逆地理 Web API 补地址与城市码），不弹高德隐私弹窗；
  - 公共代码、`SharedPreferences` 存储（`*Store`）与 Compose UI 仍在 `src/main`；
- `kotlinx-coroutines` 统一 1.10.2（与 Kotlin 2.2.10 的 JS stdlib 对齐；1.11.0 会拉高 stdlib 并触发 JS 编译器内部错误）；
  `gradle.properties` 设 `kotlin.js.yarn=false`，Node 直接用系统 Node（`shared/build.gradle.kts` 关闭 Node 分发下载）；
- 验证：`:app:testFullDebugUnitTest :app:testLiteDebugUnitTest :app:assembleFullDebug :app:assembleLiteDebug :shared:jvmTest :shared:jsNodeTest`；
  JS 生产库分发：`:shared:jsNodeProductionLibraryDistribution` → `shared/build/dist/js/productionLibrary/`。

---

# 一、去哪个网页申请什么

## 0. 一张表总览

| # | 去哪 | 做什么 | 产出 | 填到哪 |
|---|---|---|---|---|
| 1 | [lbs.amap.com](https://lbs.amap.com/) → 右上「注册」 | 注册高德开放平台账号（支持手机号 / 淘宝 / 支付宝） | 账号 | — |
| 2 | [console.amap.com/dev/user/permission](https://console.amap.com/dev/user/permission) | **个人开发者实名认证**（未认证时创建 Key 会被拦） | 认证状态 | — |
| 3 | [console.amap.com/dev/key/app](https://console.amap.com/dev/key/app) →「创建新应用」 | 建一个应用，名字填 `一趟` | 应用容器 | — |
| 4 | 同上 →「添加 Key」，服务选 **Web服务** | 申请 **Web 服务 Key** | 32 位 Key | `local.properties` → `amap.web.key` |
| 5 | 同上 →「添加 Key」，服务选 **Android平台SDK** | 申请 **Android 平台 Key**（要填 SHA1 + 包名） | 32 位 Key | `local.properties` → `amap.android.key` |
| 6 | 本机 keytool（命令见下） | 取签名证书 SHA1 | SHA1 | 申请 Android Key 时填入 |

**为什么是两个 Key**：Web 服务 Key 走 HTTP 接口（算路、POI、逆地理），按服务类型区分；
Android Key 绑定「包名 + SHA1」给 SDK 用（地图、定位、搜索）。两者不能混用，
用错会报 `INVALID_USER_SCODE` 或 `USERKEY_PLAT_NOMATCH`。

> `full` 版两个 Key 都需要；`lite` 版不含高德 Android SDK，**只需要 Web 服务 Key**，
> 可以不申请 Android 平台 Key，`local.properties` 里的 `amap.android.key` 也可以留空。

> 高德规定 **1 个 Key 只能用于 1 个应用**。本工程包名固定为 `org.caojun.yitang`，
> 如果之后拆多个 App，要为每个包名单独建 Key。

## 1. 注册账号

打开 <https://lbs.amap.com/>，右上角「注册」，用手机号注册即可。

## 2. 个人开发者实名认证（容易被漏掉）

<https://console.amap.com/dev/user/permission>

未认证时，控制台创建 Key 会提示需要先认证。个人实名认证走支付宝 / 人脸，
几分钟能完成。认证后个人开发者可以拿到各接口的免费日配额（配额在
[控制台-流量分析-配额管理](https://console.amap.com/dev/flow/manage) 查看）。

## 3. 创建应用

<https://console.amap.com/dev/key/app> → 左上「创建新应用」→ 应用名填 **一趟** → 提交。

## 4. 申请 Web 服务 Key

同一页面，应用右侧「添加 Key」：

- **Key 名称**：`yitang-web`
- **服务平台**：选 **Web 服务**（不是 Android 平台）
- 提交后得到 32 位 Key，这就是 `amap.web.key`。

用于的接口（后续阶段会用到）：

| 接口 | 文档 | 用途 |
|---|---|---|
| `v5/direction/transit/integrated` | [路径规划2.0](https://lbs.amap.com/api/webservice/guide/api/newroute) | 公交/地铁方案，含 `segments` 分段、`duration`（**含等车**）、`transit_fee` |
| `v5/direction/bicycling` | 同上 | 首末段骑行接驳 |
| `v5/direction/walking` | 同上 | 步行兜底方案 |
| `v3/place/around` | [搜索POI](https://lbs.amap.com/api/webservice/guide/api-advanced/search) | 找地铁站：`types=150500`；**地铁站出入口 `types=150501`** |
| `v3/geocode/regeo` | [地理/逆地理编码](https://lbs.amap.com/api/webservice/guide/api/georegeo) | 坐标转地址、拿城市 citycode |
| `v3/config/district` | [行政区域查询](https://lbs.amap.com/api/webservice/guide/api/district) | 输入城市名查 citycode（手动切换当前城市） |

## 5. 申请 Android 平台 Key

同页面再次「添加 Key」：

- **Key 名称**：`yitang-android`
- **服务平台**：选 **Android平台SDK**
- **Package**：`org.caojun.yitang`
- **发布版安全码 SHA1** 和 **调试版安全码 SHA1**：都填下面这一串
- 勾选服务条款 → 提交。

### SHA1 怎么取（本工程已经帮你取好了）

工作区所有 App 共用 `keystore/shared.p12`，debug 与 release 指向同一证书，
所以**调试版和发布版 SHA1 是同一个值**：

```
BC:13:42:65:36:A5:B9:15:0D:FB:5F:E4:D8:31:4D:75:B9:A7:72:6C
```

如果换了证书，自己重新取一次：

```powershell
keytool -list -v -keystore keystore\shared.p12 -alias shared -storepass android -storetype PKCS12
```

输出里的 `SHA1:` 一栏即是要填的值（`-storepass android` 是 `keystore/keystore.properties`
里的密码，该文件已 gitignore，不会泄露）。

> 如果你用的是 Android Studio 默认 debug 证书，SHA1 在
> `C:\Users\<你>\.android\debug.keystore`，密码默认 `android`，
> 那种 Key 只能给 debug 包用，**不能**填到本工程（本工程签名不是默认 debug 证书）。

## 6. 把 Key 填进 `local.properties`

`local.properties` 已被根 `.gitignore` 忽略，Key 不会进 git。打开
`YiTang/local.properties`（没有就新建），追加两行：

```properties
sdk.dir=E\:\\Android\\Sdk

amap.web.key=你的Web服务Key
amap.android.key=你的Android平台Key
```

`app/build.gradle.kts` 会读取它们：

- `amap.android.key` → 仅 `full` 版使用：通过 `manifestPlaceholders` 注入
  `src/full/AndroidManifest.xml` 的 `<meta-data android:name="com.amap.api.v2.apikey">`
  （`lite` 版 manifest 不合并这段，`amap.android.key` 可以留空）
- `amap.web.key` → 注入 `BuildConfig.AMAP_WEB_KEY`（`full`、`lite` 都用）

> 换机器或重新 clone 后 `local.properties` 不在，要重新填一遍（这是预期行为）。

---

# 二、验证 Key 是否申请对了

```powershell
cd YiTang
.\gradlew.bat :app:assembleFullDebug   # 带高德 Android SDK 的完整版
.\gradlew.bat :app:assembleLiteDebug   # 不含高德 Android SDK 的轻量版
```

安装到 arm64 真机后打开「一趟」，首页点右上角 **「Key 自检」**（仅 debug 包显示，release 包隐藏）。
`full` 版页面会显示四行状态，`lite` 版只显示 Web 服务 Key 一行和 lite 版说明（不需要 Android Key）：

| 自检项（full） | 通过标准 |
|---|---|
| Web 服务 Key | 绿点 `OK` |
| Android 平台 Key | 绿点 `OK` |
| 包名 Package | 显示 `org.caojun.yitang` |
| 签名 SHA1 | 与上面那串一致 |

然后点 **「用 Web Key 请求一次逆地理编码」**（打的是上海人民广场）：

- 返回 `HTTP 200 · status=1 · 上海市黄浦区人民广场…` → **Web Key 正确**
- 返回 `status=0 · info=INVALID_USER_KEY` → Key 填错或没选「Web服务」类型
- 返回 `status=0 · info=USERKEY_PLAT_NOMATCH` → 服务平台类型选错了
- 返回 `status=0 · info=DAILY_QUERY_OVER_LIMIT` → 当日配额用尽
- 返回 `status=0 · info=USERKEY_PLAT_NOMATCH` 或 `INVALID_USER_SCODE` → 见下方排错表

`full` 版再点 **「申请定位权限」**、同意隐私弹窗后，页面下方会显示地图（通知权限只在 Manifest 声明，运行时暂不申请，等做分段导航时再加）：

- **地图能渲染出上海人民广场** → **Android Key 正确**（Key 错时地图白屏）
- 定位蓝点出现 → 定位权限与 SDK 正常

`lite` 版不弹高德隐私弹窗、也不显示地图预览；路线页地图用高德静态地图 Web API 做底图，再由 Canvas 叠加路线/换乘点（无 Key 或加载失败时退回自绘示意图），定位走系统 `LocationManager`，首次使用会申请系统定位权限。

## 常见错误码

| info / 现象 | 原因 | 处理 |
|---|---|---|
| `INVALID_USER_KEY` | Key 不存在或抄错 | 对照控制台重新复制 |
| `USERKEY_PLAT_NOMATCH` | 用 Android Key 打 Web 接口（或反过来） | 换成对应类型的 Key |
| `INVALID_USER_SCODE` | SHA1 / 包名与申请时不一致 | 确认填的是 `shared.p12` 的 SHA1、包名是 `org.caojun.yitang` |
| `DAILY_QUERY_OVER_LIMIT` | 当日配额用尽 | 看 [配额管理](https://console.amap.com/dev/flow/manage)，个人免费额度有限，**组合方案一次搜索要 10~30 次调用，必须做缓存与预筛** |
| 地图白屏、无任何报错 | 隐私合规接口没调用，或 Android Key 错 | 首次启动必须同意隐私弹窗；再核对 Key |
| `MISSING_USER_APPKEY` | manifest meta-data 没注入 | 确认 `local.properties` 里 key 名是 `amap.android.key`，且改完要重新 build |
| so 报错 / 只支持 arm64 | 本工程 `abiFilters` 只带 arm64-v8a | 用 arm64 真机，x86 模拟器跑不了（工作区约定） |

---

# 三、相关文档链接

| 内容 | 链接 |
|---|---|
| 控制台（应用 / Key / 配额） | <https://console.amap.com/dev/key/app> |
| 个人开发者认证 | <https://console.amap.com/dev/user/permission> |
| 流量与配额查询 | <https://console.amap.com/dev/flow/manage> |
| Android 地图 SDK · 获取 Key | <https://lbs.amap.com/api/android-sdk/guide/create-project/get-key> |
| Android 地图 SDK · Gradle 集成 | <https://lbs.amap.com/api/android-sdk/guide/create-project/android-studio-create-project> |
| Android 地图 SDK · 隐私合规 / 混淆规则 | <https://lbs.amap.com/api/android-sdk/guide/create-project/dev-attention> |
| Web 服务 · 路径规划 2.0（公交/骑行/步行） | <https://lbs.amap.com/api/webservice/guide/api/newroute> |
| Web 服务 · 搜索 POI（找地铁站） | <https://lbs.amap.com/api/webservice/guide/api-advanced/search> |
| Android URI API（可选：分段调起高德 App） | <https://lbs.amap.com/api/uri-api/guide/travel/route> |
| 隐私权政策 | <https://lbs.amap.com/home/privacy> |

依赖坐标（已在 `gradle/libs.versions.toml` 固定版本，来自 Maven Central）：

```kotlin
// 仅 full flavor 引入
add("fullImplementation", "com.amap.api:3dmap-location-search:11.3.100_loc11.3.101_sea9.8.1")
```

该合并包**同时包含 3D 地图 + 定位 + 搜索**，自带 so，不需要手动下载 jar/aar 拷进 `libs/`；
只有 `full` flavor 依赖它，`lite` 的依赖树里没有 `com.amap.api`。
不要与 `com.amap.api:navi`（导航 SDK）同时引入——本项目第一版用自研轻量导航，不引导航 SDK。

---

# 四、构建与运行

工程用 Gradle product flavor 提供两个变体（同一个包名 `org.caojun.yitang`，可以互相覆盖安装）：

| Flavor | 高德 Android SDK | 地图 | 定位 | 需要的 Key | debug APK 体积约 |
|---|---|---|---|---|---|
| `full` | 包含 | 高德 MapView 底图 | 高德定位 SDK | Web + Android | 55 MB |
| `lite` | 不含 | 高德静态地图底图 + Canvas 叠加路线/换乘点（失败回退自绘，无手势缩放） | 系统 `LocationManager` + 逆地理 Web API | 仅 Web | 约 12 MB |

```powershell
cd YiTang
.\gradlew.bat :app:assembleFullDebug   # → app/build/outputs/apk/full/debug/app-full-debug.apk
.\gradlew.bat :app:assembleLiteDebug   # → app/build/outputs/apk/lite/debug/app-lite-debug.apk
.\gradlew.bat :app:assembleFullRelease
.\gradlew.bat :app:assembleLiteRelease
.\gradlew.bat :app:testFullDebugUnitTest "-Pskip.integration=true"
.\gradlew.bat :app:testLiteDebugUnitTest "-Pskip.integration=true"
```

用 opencode-toolkit 的 `/install` 安装（通用工具，认识任意 flavor 名）：

```text
/install YiTang full                  # 构建并安装 full debug，自动启动
/install YiTang lite                  # 构建并安装 lite debug
/install YiTang lite release          # lite release 包
/install YiTang lite release clean    # 先 clean 再构建
```

- 除 `release`、`clean` 两个关键字外，其余参数一律当作 Gradle flavor 名，
  工具动态拼 `assemble<Flavor><BuildType>`，不写死 `full` / `lite`；
- 不传 flavor 且输出目录存在多个 flavor 时，工具会列出候选并提示指定 flavor，不会误装旧产物；
- 其它无 flavor 的工程继续 `/install <project> [release] [clean]` 不变。

> APK 只带 `arm64-v8a`，x86 模拟器无法运行。

## 网页版（单 HTML，免安装）

lite 版功能另做了一份纯网页版：源码在 `web/`，**最终只分发 `web/index.html` 一个文件**。
规划算法、解析与缓存编解码直接复用 `shared` 的 Kotlin/JS 生产库，网页层只负责界面与浏览器 API。

在线直接打开（需仓库 `main` 已推送）：<https://raw.githack.com/fourmigh/AndroidProjects/main/YiTang/web/index.html>

**不内置高德 Key**：首次打开停在「填写高德 Web 服务 Key」门禁页，写明申请步骤并提供可点击直达的链接
（[控制台创建应用 / Key](https://console.amap.com/dev/key/app)、[注册账号](https://lbs.amap.com/)、
[个人实名认证](https://console.amap.com/dev/user/permission)、
[申请教程](https://lbs.amap.com/api/webservice/guide/create-project/get-key)、
[配额管理](https://console.amap.com/dev/flow/manage)）。使用者填自己的 **Web服务** Key 后，
页面调用 `v3/geocode/regeo` 校验有效（区分 Key 无效 / 配额用完 / 服务平台不匹配），保存到浏览器 `localStorage`，
之后直接进首页，刷新不再重复校验。同一份 HTML 发给别人，各自填各自的 Key、消耗各自的账号配额。

构建（改过 `shared` 或 `web/src` 后重新生成）：

```powershell
cd YiTang
.\gradlew.bat :shared:jsNodeProductionLibraryDistribution   # 生成 shared/build/dist/js/productionLibrary/
node web\build.mjs                                          # 生成单文件 web/index.html（约 1.3 MB）
```

- `web/build.mjs` 把 `web/src/style.css`、`shared` 的 Kotlin/JS 生产库与 `web/src/app/01-core.js` ~ `09-main.js`
  按顺序内联进 `web/src/index.template.html` 的同一个 IIFE，无外部脚本 / 样式请求，拷走单个 HTML 即可用；
- 网页层功能：地点 / 城市搜索、浏览器定位（WGS-84→GCJ-02 后调逆地理）、骑行参数、路线卡片 / 展开详情 / 线路胶囊、
  高德静态地图底图 + Canvas 叠加（Web 墨卡托投影，地图失败或无网时回退自绘网格）、`localStorage` 结果缓存
  （启用 / 禁用、太近不规划、匹配半径、参数分组、只读查看、刷新 / 删除 / 清空二次确认）、
  长按路线卡片生成分享图（支持 `navigator.share` 时直接分享文件，否则弹出预览可保存 PNG）；
- 差异与限制：
  - 只需要 **Web 服务 Key**（不绑定包名 / SHA1 / 域名，无需安全密钥），申请时服务平台选「Web服务」，默认不设 IP 白名单；
  - Key 保存在使用者本地 `localStorage`，每次高德请求的 URL 中会明文携带 Key，这是纯前端直连的固有代价；
  - 建议用系统浏览器打开；直接 `file://` 双击打开时，部分浏览器可能限制定位、`CacheStorage`、下载 / 剪贴板，
    页面会回退处理（地图失败时用自绘网格 + 路线）；
  - 缓存与分享数据都只在本机浏览器里，不会上传到任何服务器（除高德 API 请求外）。

---

# 五、合规与限制（重要）

1. **只用开放平台 API**，不抓包、不逆向高德地图 App 的私有接口。
2. **Web Key 放在客户端理论上可被反编译提取**。个人自用可接受；
   若要分发 APK 或开源，改成自建轻量代理（签名 + 限流 + 缓存）再暴露接口。
   网页版不内置 Key，由每个使用者填写自己的 Key 并存在本地 `localStorage`，请求 URL 中会明文携带该 Key。
3. **隐私合规是硬要求（full 版）**：`MapsInitializer.updatePrivacyShow/Agree`、
   `ServiceSettings.updatePrivacyShow/Agree` 必须在构造 `MapView` / `PoiSearch` 之前调用，
   否则地图白屏。本工程已在 `MainActivity` 里用首次启动弹窗处理；
   `lite` 版不引入高德 Android SDK，启动不弹高德隐私弹窗。
4. **共享单车没有开放实时数据**：只能规划骑行路线，不能保证地铁站有车，
   产品文案不得承诺「有车可骑」。
5. **公交/地铁段没有官方导航 SDK**：只能做乘车引导 + 到站提醒；
   地铁内 GPS 不可用，到站提醒以「手动确认」为主，定位只是辅助。
6. **公交数据可能临时改线**：算路时传 `date` / `time`，界面提示「以现场为准」。
7. **商用/上架**需另行确认高德商用授权、地图审图号与测绘合规；本项目定位是个人自用。

---

# 六、接口实测速查（上海，2026-12 已验证）

两个 Key 均已申请并验证通过，以下字段结构来自真实响应，**与官方文档有出入的地方以本节为准**。

> Key 本身写在 `local.properties`（已 gitignore），不要贴进本文件。

## 6.1 公交/地铁 `v5/direction/transit/integrated`

```
route.transits[]
├─ cost.duration        总时长，秒，含等车时间 ← 2948
├─ cost.transit_fee     票价，字符串 ← "7.0"
├─ distance / walking_distance
└─ segments[]
   ├─ walking           首末段及换乘步行
   │  ├─ cost.duration / distance / origin / destination
   │  └─ steps[] → instruction, distance, polyline.polyline   ← polyline 是对象！
   ├─ bus               ⚠️ 地铁也走这个字段，不走 railway
   │  └─ buslines[]
   │     ├─ type        判断依据：「地铁线路」/ 公交线路
   │     ├─ name        地铁2号线(浦东1号2号航站楼--蟠祥路·国家会计学院)
   │     ├─ cost.duration / distance
   │     ├─ departure_stop / arrival_stop  → name + location
   │     ├─ via_num     乘坐站数
   │     ├─ via_stops[] → name + location   ← 中间站全给，可做「剩余几站」
   │     ├─ station_start_time / station_end_time   首末班车 ← 0537 / 2330
   │     └─ start_time / end_time  实测常为空
   ├─ railway           ⚠️ 只承载跨城火车，不是地铁
   │  └─ name, trip, time, spaces, distance, departure_stop, arrival_stop, type
   └─ taxi              打车段（price / polyline / startpoint…）
```

**最容易写错的一点**：地铁分段在 `segments[].bus.buslines[]` 里，`type` 才是「地铁线路」。
`segments[].railway` 只有跨城火车（如 `Z172(上海-哈尔滨西)`、`G7024(上海-南京)`）。
按 `railway` 判地铁会导致所有方案都识别不出地铁。

**第二点**：`walking.steps[].polyline` 是 `{"polyline": "..."}` 对象；
`bicycling.steps[].polyline` 是裸字符串。两者解析不能共用一个函数。

## 6.2 骑行 `v5/direction/bicycling`

```
route.paths[]
├─ duration             ⚠️ 在 path 顶层，不在 cost 里 ← 1628（实测）
├─ distance
└─ steps[]
   ├─ cost.duration     step 级时长在 cost 里 ← 44
   ├─ instruction / road_name / step_distance / orientation
   ├─ navi.action       右转 / 左转 …（轻量导航的转向提示来源）
   └─ polyline          裸字符串 "lon,lat;lon,lat;…"
```

- 官方文档写「`show_fields=cost` 返回 duration」，实测 `cost` 为空，
  duration 一直在 `path` 顶层。**按文档取 `cost.duration` 会拿到 null。**
- **实测隐含速度只有 6.6~8 km/h**（4.5 km/h 是步行对照），比真实骑行慢不少。
  短距离还会绕路：请求 500 m 直线，实际返回 2209 m 路径。
  → 评分时不能直接信 API 时长，要按 `distance / 预设车速` 二次校验，
  并且**短距离(<1 km)骑行接驳几乎肯定比步行慢**，替换阈值下限不能太低。

## 6.3 步行 `v5/direction/walking`

`path.cost.duration`、`path.distance`、`steps[].polyline.polyline`（同公交步行，是对象）。
上海实测 2715 m / 2172 s ≈ 4.5 km/h。

## 6.4 周边找地铁站 `v3/place/around?types=150500`

- 返回会**混入 `typecode=150501` 出入口子项**，且真正的 `150500` 站点常被排到后面。
  `offset=3` 时一条 150500 都没有，`offset=6` 才出现。
  → **`offset` 给 ≥10，再按 `typecode` 过滤。**
- 出入口 `150501` 恰好是骑行接驳要的终点（比站中心准），别当噪音丢掉。
- 实测样例：`人民广场(地铁站) BV10024678`、`虹桥火车站地铁站A出口 BX10026266`。

## 6.5 换乘策略实测

| strategy | 含义 | 实测（人民广场→虹桥火车站） |
|---|---|---|
| 0 | 推荐 | 3 个方案，2948s / 3296s / 3552s；其中 2948s = 首段步行 910s + 地铁 1950s + 末段步行 88s |
| 6 | **地铁图模式** | 1 个方案，**纯地铁 1950s，1 段，不含首末步行** |
| 7 | 地铁优先 | 2 个方案，2948s |
| 8 | 时间短 | 2 个方案，2948s |

对比方式要注意：`strategy=6` 的 1950s **只是地铁核心**，不能直接和 `strategy=0`
的 2948s 比大小（后者含 998s 首末步行）。正确用法是：

```
strategy=0  总 2948s  = 步行 998s + 地铁 1950s
strategy=6  核心 1950s = 地铁 1950s  → 首末段自己用骑行补
骑行接驳预算 = 2948 - 1950 - 3min 取还车缓冲 = 818s（13.6 分钟）
只要两端骑行总耗时 < 818s，混合方案就比纯步行接驳快
```

也就是说 `strategy=6` 把「地铁核心」和「接驳」解耦了，**这正是混合出行算法要的形态**。

`strategy=6` 的硬性要求（实测踩过的坑）：
- 必须同时传 `originpoi` + `destinationpoi`，且**都是地铁站的 150500 POI id**；
- `origin` / `destination` 坐标要与该 POI 对应，不能一个是站、一个是别的地方；
- 参数不满足时返回 `status=0 · info=INVALID_PARAMS`，
  参数都对但两端没地铁时返回 `status=1 · transits=0`（**不是报错，是无解**）。

→ 第二阶段「地铁核心 + 首末骑行接驳」就用 `strategy=6`：
先 `types=150500` 找两端候选站，再对站对调 `strategy=6`，比 `strategy=0` 更快更纯。

## 6.6 请求量与配额参考

一次完整规划（`strategy=0` + `strategy=2` 各一次，必要时站点枚举 6 次）通常 **10~15 次调用**；
若站点枚举全部命中，会接近 **18 次**。个人免费日配额有限，
所以客户端做了三层控制：

- **请求节流**：两次请求至少间隔 250ms，避免突发触发 `CUQPS_HAS_EXCEEDED_THE_LIMIT`；
- **QPS 重试**：撞到 `CUQPS` 时等 600ms 重试一次，不让一条基线因为限流整体丢失；
- **预算上限**：`maxRideCalls = 24`，一次规划最多发这么多骑行请求。

- 公交查询：1 次 `strategy=5` 算路径基线 + 终点侧最多 3 个公交站；起点侧先查最近 3 站，0 换乘查不到时扩大到最多 10 站（同一页 POI 最近 25 个内），每站 1 次算路 + 命中 0 换乘后的骑行请求（`maxRideCalls = 24` 封顶）。
- 都查（界面固定模式）：地铁、公交**各自完整跑一遍**（地铁 0/2(+6) + 地铁枚举，公交 1 次 `strategy=5` + 公交枚举），请求量约为两者之和；两边骑行配额各自独立（最多 2 × 24 次），各按结果过滤规则输出后再合并；有地铁方案时公交只保留 0 换乘（高德直达 / 首辆公交截断 / 公交站枚举），只有没有地铁方案时才保留公交换乘方案。

---

# 七、后续开发计划

## 已完成：阶段 2 — Web API 客户端与解析

```
app/src/main/java/org/caojun/yitang/
├── domain/
│   ├── Model.kt              Leg/Route/Stop/TransitLeg/TrainLeg/MetroStation + Vehicle 词表
│   ├── Poi.kt                搜索结果 Poi + 站点类型 PoiKind（地铁站/出入口/公交站）
│   └── AmapResult.kt         Ok/Err 归一化 + AmapErrorKind 分类
└── data/
    ├── AmapApi.kt           5 个接口的 URL 拼装 + HttpTransport 抽象 + 节流/QPS 重试
    ├── Json.kt              高德字段类型不稳（""/[]/数字混用）的安全取值
    ├── Geo.kt               polyline 解析，兼容对象/裸字符串/空格分隔
    ├── TransitParser.kt     公交/地铁/火车/打车分段
    ├── PathParser.kt        骑行 + 步行
    ├── PoiParser.kt         地铁站 150500 / 出入口 150501 / 公交站 150700
    └── CityParser.kt        行政区查询 response → City(name, citycode)
app/src/test/java/org/caojun/yitang/
├── Fixtures.kt              读取 test/resources 下的真实响应
├── TransitParserTest.kt     16 个
├── AmapApiTest.kt           13 个（假 transport，不走网络）
├── PathParserTest.kt        7 个
├── PoiParserTest.kt         13 个
├── CityParserTest.kt        3 个（城市 citycode 解析与过滤）
├── VehicleTest.kt           5 个（type 词表与优先级）
├── AmapErrorKindTest.kt     5 个（错误码分类）
└── AmapIntegrationTest.kt   8 个（真实网络）
app/src/test/resources/      7 份上海真实响应 fixture（strategy 0/5/6、跨城火车、骑行、步行、地铁站 POI）
```

设计要点：

- **`HttpTransport` 是 fun interface**，单测注入假实现，URL 拼装与解析都能离线测；
  `AmapHttpTransport` 才是真实 HttpURLConnection（8s 连接 / 15s 读取超时）。
- **解析全部走 `Json.str/int/double/obj/arr`**，不直接 `getInt`——
  高德同一字段会返回 `""`、`[]`、数字、字符串四种形态。
- **`Geo.stepPolyline()` 先取对象再取裸字符串**，一个函数吃下步行与骑行两种格式。
- **`AmapResult` 不抛异常**：网络失败 → `NETWORK_*`，body 畸形 → `MALFORMED_BODY`，
  高德报错 → 原样透传 info；`AmapResult.Err.kind` 把它分成 KEY / QUOTA / NETWORK / MALFORMED 等几类。

跑测试：

```powershell
cd YiTang
.\gradlew.bat :app:testFullDebugUnitTest                # full flavor；lite 用 :app:testLiteDebugUnitTest
.\gradlew.bat :app:testFullDebugUnitTest --tests "*ParserTest"   # 只跑指定测试（lite 同理）
```

集成测试读 `local.properties` 的 `amap.web.key`，没 key 时自动 `assume` 跳过。

## 已完成：阶段 3 — 混合方案生成

```
shared/src/commonMain/kotlin/org/caojun/yitang/
├── domain/
│   ├── AmapResult.kt          从 data 移过来：planner 不能反向依赖 data
│   ├── RoutePlan.kt           Place / RouteDataSource（suspend）/ PlannerConfig / PlanResult / PlanTag
│   ├── RideSettings.kt        用户在首页可调的三项参数（内部按米存）
│   ├── CacheSettings.kt       缓存开关 / 太近不规划 / 匹配半径
│   ├── PlanCache.kt           最终结果缓存匹配与替换（按 RideSettings 分组）
│   ├── RawPlanCache.kt        原始数据快照 + CachingRouteDataSource（原始响应复用/POI 覆盖式缓存）
│   ├── Scorer.kt              等效时间评分、去重键、打标签
│   ├── Model.kt / Poi.kt / City.kt
│   └── MixedRoutePlanner.kt   核心：基线 → 替换/插入 → 评分去重（suspend）
└── data/
    ├── Json.kt / Geo.kt       解析工具（kotlinx.serialization / 坐标串）
    ├── *Parser.kt             公交 / 骑行 / 步行 / POI / 城市响应解析
    ├── PlanCacheCodec.kt      最终结果缓存 JSON 编解码（另含设置/结果 JSON 入口）
    ├── RawPlanCacheCodec.kt   原始数据缓存 JSON 编解码（复用 Route/Place 编解码）
    ├── AmapApi.kt             高德 Web API 客户端（suspend + 协程节流 / QPS 重试）
    ├── AmapRouteDataSource.kt RouteDataSource 的高德实现（适配 Place → 坐标串 + citycode）
    └── PlanJson.kt            JSON 进出规划门面（JVM/JS 共用）
shared/src/androidMain/.../data/AmapHttpTransport.kt  Android 传输（HttpURLConnection）
shared/src/jvmMain/.../data/AmapHttpTransport.kt      JVM 传输（同实现，供 jvmTest）
shared/src/jsMain/.../
├── data/AmapHttpTransportJs.kt   JS 传输：消费 setHttpTransport 注入的 Promise
└── api/YiTangJsApi.kt            @JsExport 门面：plan / setHttpTransport / 默认设置 / 模式列表
shared/src/commonTest/...        SharedSmokeTest / SharedCoreTest / RawCacheTest（JVM 16 个；JS 另含 JsBridgeTest 共 18 个）
app/src/main/java/org/caojun/yitang/
├── MainActivity.kt             入口（按 BuildConfig.AMAP_SDK_ENABLED 区分 full/lite）
├── data/*Store.kt              SharedPreferences 持久化
└── ui/ ...                     公共 Compose 界面
app/src/full/java/org/caojun/yitang/
├── AmapSdkBridge.kt            full：高德 SDK 隐私合规 + 读取 Android Key
├── data/AmapLocationProvider.kt  full：高德定位 SDK
└── ui/RouteMapView.kt / MapSection.kt  full：高德 MapView
app/src/full/AndroidManifest.xml   full：Android Key meta-data + WIFI 权限
app/src/lite/java/org/caojun/yitang/
├── AmapSdkBridge.kt            lite：空实现
├── data/AmapLocationProvider.kt  lite：系统 LocationManager + WGS-84→GCJ-02 + 逆地理 Web API
└── ui/RouteMapView.kt / MapSection.kt  lite：静态地图 Web API 底图 + Canvas 叠加路线（失败回退自绘）/ 占位
app/src/test/java/org/caojun/yitang/
├── PlannerFixtures.kt         假数据源 + 合成路线构造器（RouteDataSource 为 suspend）
├── MixedRoutePlannerTest.kt   90 个（测试体包 runBlocking）
├── RawCacheReuseTest.kt       4 个（原始数据跨模式重放/改参数重算/补缺请求）
├── ScorerTest.kt              22 个
├── RideSettingsTest.kt        7 个
├── JiuhuaBaselineTest.kt      3 个
└── PlannerIntegrationTest.kt  9 个（真实网络）
```

### KMP 共享层与 JS 门面（小程序前置）

- `shared` 让 Android/JVM 与 Kotlin/JS 运行同一份算法、解析与缓存编解码：
  `:shared:jvmTest`（16 个）与 `:shared:jsNodeTest`（18 个，含 `JsBridgeTest` 验证 Promise 桥接）。
  `commonTest` 用最小内联 JSON 覆盖 City/Poi/Path/Transit 解析、PlanCacheCodec、RawPlanCacheCodec/CachingRouteDataSource、
  `PlanJson` 端到端规划（含骑行替换）；原 `app/src/test` 的 252 个真实 fixture / 集成用例仍跑 JVM。
- 小程序（或浏览器）侧使用导出模块（`:shared:jsNodeProductionLibraryDistribution`
  生成到 `shared/build/dist/js/productionLibrary/`，生产编译 JS + 依赖约 1.1 MB）：

  ```js
  const api = require('./YiTang-shared').org.caojun.yitang.api
  // 小程序：把 wx.request 适配成 url => Promise<string>
  api.setHttpTransport((url) => new Promise((resolve, reject) => {
    wx.request({
      url, method: 'GET',
      success: r => resolve(typeof r.data === 'string' ? r.data : JSON.stringify(r.data)),
      fail: reject,
    })
  }))
  api.plan(JSON.stringify({
    webKey: '你的 Web 服务 Key',
    origin: { name: '人民广场', lng: 121.4737, lat: 31.2304, cityCode: '021' },
    destination: { name: '徐家汇', lng: 121.49, lat: 31.22, cityCode: '021' },
    settings: { minWalkM: 800, maxRideM: 5000, rideSpeedKmh: 15, transportMode: 'METRO' }
  })).then(json => JSON.parse(json))
  // 成功：{ ok: true, result: { routes: [...], baseCount, rideCallCount, ... } }
  // 失败：{ ok: false, error: '...', info?, infocode?, kind? }
  ```

  导出函数：`plan(requestJson): Promise<string>`、`setHttpTransport(handler)`、
  `defaultRideSettingsJson()`、`transportModesJson()`；TypeScript 声明为 `YiTang-shared.d.ts`。
  `request.settings` 可省略（用默认值），字段对应 `RideSettings`；`result` 与缓存里的 `PlanResult` 同构。
- **待小程序阶段再做**：`wx.getStorage/wx.setStorage`、定位、地图组件与页面 UI；
  当前 `app` 的 `*Store` / 定位 / Compose 不进 shared。

### 查询算法流程图

> 当前实现即以下流程：**高德原始基线整体只展示最优 3 条 + 本地生成的 0 换乘方案全部保留**；
> 都查 = 地铁、公交各按单查规则过滤后合并。
> 图中数字（`strategy=0/2/5/6`、`alternatives`、`3 站`、`maxRideM`、`24 次` 等）的完整含义见本节末尾的「数字与参数速查表」。

#### 流程图 1：单模式查询与候选生成（地铁 / 公交共用，都查的每一遍也走这里）

```
planSingle(origin, destination, mode)
│
├─ ① 基线请求（strategy = 高德公交算路策略编号；×N = AlternativeRoute 备选条数）
│   ├─ METRO：strategy=0（推荐）      ×5 条备选（失败 → 返回错误）
│   │          strategy=2（最少换乘）   ×5 条备选（失败忽略）
│   │          起终点都有 150500 地铁站 POI 时 strategy=6（地铁图）×5 条备选（失败忽略）
│   └─ BUS  ：strategy=5（不乘地铁）   ×10 条备选（失败 → 返回错误）
│
├─ ② 去重 + 方案类型过滤
│   ├─ METRO：hasMetro || !hasBus（混合算地铁，排除纯公交）
│   └─ BUS  ：hasBus && !hasMetro（只留纯公交）
│
├─ ③ 候选 variants 初始化为 baselines 原样
│   │
│   ├─【两种模式都做】地铁换乘截断 metroTransferThenRide
│   │     对每条含地铁的基线：
│   │       最后一段地铁之后还有 TransitLeg（换乘乘车段）才触发
│   │       候选站 = 最后一段地铁的 viaStops + to
│   │       按到终点直线距离升序 → 过滤直线 > maxRideM（默认 5000m）→ 最多试 3 站（MAX_TRUNCATE_STOPS）
│   │       发骑行请求，实际距离 ≤ maxRideM 的第一站生效：
│   │         生成「… → 地铁 → 骑行」；首段步行 ≥ minWalk（默认 800m）时再生成「骑行 → 地铁 → 骑行」
│   │         若截断后只剩一段地铁（无其他公交/火车/打车）：
│   │           查「该地铁上车站 → 截断下车站」strategy=2、alternatives=2 的纯地铁票价
│   │           查到且 > 0 → 用它替换原方案总价；失败 → 回退原总价
│   │
│   ├─【METRO】纯地铁 0 换乘原方案票价重算 revalueMetroBaselineFares（在 variants 初始化之前）
│   │     对每条纯地铁 0 换乘基线（一段地铁、无公交/火车/打车）：
│   │       查「上车站 → 原下车站」strategy=2、alternatives=2 的票价
│   │       只接受 0 换乘、单段地铁、同一线路、终点站匹配的方案（多个取最低价）
│   │       票价 > 0 → 用查询值替换原方案 fareYuan；失败/无匹配 → 保留高德原 transit_fee
│   │
│   ├─【METRO】纯地铁 0 换乘提前下车省钱 metroEarlyAlightCheaper
│   │     对每条上述纯地铁 0 换乘基线：
│   │       原下车站基准查不到 → 不处理
│   │       候选下车站 = 地铁 viaStops 最后 3 个中间站（提前 1~3 站），按到终点直线距离升序
│   │       过滤直线 > maxRideM（默认 5000m）的站
│   │       逐个查「上车站 → 提前下车站」strategy=2、alternatives=2 的票价：
│   │         只接受 0 换乘、单段地铁、同一线路、终点站匹配的方案（多个取最低价）
│   │       票价严格低于「原下车站基准票价」才发骑行请求（实际距离 ≤ maxRideM）
│   │       生成「… → 地铁（提前下车）→ 骑行」；首段步行 ≥ minWalk 时再生成「骑行 → 地铁 → 骑行」
│   │       不提前返回：多个更便宜的站全部生成
│   │
│   ├─【BUS】
│   │   ├─ 第一辆公交截断 firstTransitThenRide（对每条纯公交换乘基线）
│   │   │     第一段公交之后还有 TransitLeg 才触发
│   │   │     候选下车站 = 第一段公交的 viaStops + to，按到终点直线距离取前 3（MAX_TRUNCATE_STOPS）
│   │   │     发骑行请求，实际距离 ≤ maxRideM（默认 5000m）的第一站生效：
│   │   │       生成「… → 公交A → 骑行」；首段步行 ≥ minWalk（默认 800m）时再生成「骑行 → 公交A → 骑行」
│   │   │
│   │   └─ 站点枚举开关开 → enumerateBusStops
│   │         起/终点周边公交站 POI（types=150700，offset=25 最近 25 站；直线 600m ~ maxRideM）
│   │         终点侧取最近 3 站；起点侧先取最近 3 站
│   │         0 换乘查不到 → 起点侧扩大到最多 10 站（同一页 POI，不额外翻页）
│   │         终点侧：查「起点 → 公交站」strategy=5（不乘地铁）, alternatives=2（2 条备选）
│   │         起点侧：查「公交站 → 终点」strategy=5（不乘地铁）, alternatives=2（2 条备选）
│   │         只留 transfers==0 && hasBus && !hasMetro
│   │         拼骑行（骑行 → 公交 / 公交 → 骑行；另一端步行 ≥ minWalk 再加骑行）
│   │
│   ├─【METRO】
│   │   ├─ 有「干净直达」（transfers==0 且无打车）
│   │   │     → 只对这些直达做首末骑行替换（START / END / START+END），不枚举地铁站
│   │   └─ 没有干净直达
│   │         ├─ 含打车的直达先做首末替换（打车 → 骑行）
│   │         ├─ 站点枚举开关开 → enumerateStations
│   │         │     起/终点周边地铁站 POI（types=150500/150501，offset=25；直线 600m ~ maxRideM，每侧最多 3 站）
│   │         │     查「站 → 终点 / 起点 → 站」strategy=2（最少换乘）, alternatives=2（2 条备选）
│   │         │     只留 transfers==0，拼骑行（骑行 → 地铁 / 地铁 → 骑行）
│   │         └─ 枚举也没找到 → 退化为给换乘基线做首末骑行替换
│   │
│   └─【BUS 的首末替换分支】
│       ├─ 有干净直达 → 只给干净直达做首末骑行替换
│       └─ 没有干净直达 → 直达基线 + 换乘基线做首末骑行替换
│
├─ ④ 剔除仍含打车的方案（excludeTaxiRoutes=true；先替换再剔除）
│
├─ ⑤ 评分排序：Scorer.equivalentSeconds
│     固定按总时长升序：durationS 升序，equivalentSeconds 兜底
│
├─ ⑥ 去重：按 Scorer.dedupeKey（必须在 take(topK) 之前）
│
├─ ⑦ 单遍结果过滤（地铁 / 公交两遍各自应用）
│   ├─ 高德原始基线（不区分直达/换乘，同一池子；含打车替换成骑行的版本）
│   │     → 按 ⑤ 的排序只保留最优的 3 条（可比较多方案，但不刷屏）
│   ├─ 本地生成的 0 换乘方案（截断 / 站点枚举 / 首末替换产生的 transfers==0）
│   │     → 全部保留，不占 3 条名额
│   └─ 本地生成的换乘变体（transfers > 0 且不是原始基线）
│         → 不展示
│
└─ ⑧ take(topK=20 条) → Scorer.assignTags → 返回 PlanResult
```

#### 流程图 2：都查（`transportMode == ALL`）

```
plan(origin, destination)
│
├─ 第 1 遍：transportMode=METRO，完整走流程图 1（含 ⑦ 结果过滤）
├─ 第 2 遍：transportMode=BUS，  完整走流程图 1（含 ⑦ 结果过滤）
│     两遍串行；各自基线请求、枚举、骑行配额（各 maxRideCalls=24 次）、topK=20 独立
│
├─ 两边都成功 → 合并前公交结果过滤
│     ├─ 地铁侧有含地铁方案 → 公交只留 transfers==0（高德直达 / 首辆公交截断 / 公交站枚举）
│     └─ 高德没有地铁方案（只有公交）→ 保留公交换乘方案（原始最优 3 条）
│
├─ mergeAll：合并两边 routes → 重新算 equivalentSeconds
│     → 按总时长排序 → 按 dedupeKey 去重 → 重新 assignTags
│     → 不再二次截断；诊断计数相加
│
├─ 一边成功一边失败 → 返回成功的一边
└─ 两边都失败 → 返回地铁侧错误（优先）
```

#### 流程图 3：App 查询入口与两层缓存（`PlanController.plan`）

```
plan(origin, dest, forceRefresh)
│
├─ 起终点直线距离 < minTripM（默认 500m）→ 直接提示「太近不规划」（0 请求）
│
├─ !forceRefresh && cacheEnabled 且当前 RideSettings 命中最终结果缓存
│   （起终点分别在匹配半径 matchRadiusM 内，默认 300m）→ 直接返回
│
├─ 未命中 → 找同起终点（匹配半径内）的原始数据快照
│   ├─ 有快照 → CachingRouteDataSource 重放流程图 1/2
│   │             已有原始响应本地复用，只对缺失请求调高德并回写快照
│   │             网络请求数为 0 → 标记「使用缓存结果」
│   └─ 无快照 → 新建快照正常请求高德，成功响应写入原始缓存
│
├─ 规划成功 → 写入最终结果缓存（按完整 RideSettings 分组）
├─ forceRefresh → 跳过两层缓存；成功后替换原始快照并清掉同起终点旧最终结果
└─ 规划失败 → 不写最终结果（刷新失败保留旧缓存；已拿到的原始成功响应仍保留）
```

#### 数字与参数速查表

**高德接口参数（流程图中出现的数字）**

| 数字 / 名称 | 含义 |
|---|---|
| `strategy=0` | 公交算路策略：**推荐方案**（高德默认，综合最优） |
| `strategy=2` | 公交算路策略：**最少换乘**（用户不要换乘时靠它拿直达 / 少换乘方案） |
| `strategy=5` | 公交算路策略：**不乘地铁**（只返回普通公交 / 电车方案，公交模式使用） |
| `strategy=6` | 公交算路策略：**地铁图**（纯地铁核心；起终点必须都是 150500 地铁站 POI，传 `originpoi` / `destinationpoi`） |
| `alternatives=5 / 10 / 2` | 高德 `AlternativeRoute` 参数：一次请求最多返回几条备选方案（地铁推荐 / 最少换乘基线各 5 条，公交 `strategy=5` 10 条，站点枚举各 2 条；骑行 `alternative_route=1` 条） |
| `types=150500` | 高德 POI 分类码：地铁站 |
| `types=150501` | 高德 POI 分类码：地铁出入口（实际请求 150500 时会混入） |
| `types=150700` | 高德 POI 分类码：公交站（会混入 150704 等子类，由 `PoiKind` 过滤） |
| `offset=25` | 周边 POI 搜索单页返回条数上限（`STATION_POI_OFFSET=25`） |
| `radius` 上限 50km | 高德 `v3/place/around` 搜索半径上限（`MAX_AMAP_POI_RADIUS_M=50_000`）；本项目取 `maxRideM`，低于 `MIN_STATION_SEARCH_M=1000m` 时按 1000m 兜底 |
| `city1/city2=021` | 城市编码（上海 `021`） |
| `show_fields=cost,polyline,navi` | `transit` 请求要求返回的字段：费用 / 折线 / 导航 |
| `onBoard` / `transfers` | 乘车段数 - 1：`transfers==0` 是一趟直达，1 是一次换乘；`transfers==0` 且无打车才算「干净直达」 |
| `START / END / START+END` | 首末骑行变体的三种替换组合：只替换起点端 / 只替换终点端 / 两端都替换（对应 3 个变体，加上原样共 4 条候选） |

**算法参数与数量限制**

| 数字 / 名称 | 含义 |
|---|---|
| `maxRideM=5000`（5km） | 「骑行最远」默认值：实际骑行距离上限；同时决定站点枚举的 POI 搜索半径与直线过滤上限 |
| `minWalkToReplaceM=800`（800m） | 「步行超过」默认值：首末步行短于它不换骑行；也用于判断枚举/截断方案另一端是否再加骑行 |
| `minRideToStationM=600`（600m） | 站点枚举时站点到起终点直线距离下限（太近不值得骑） |
| `maxStationsPerSide=3` | 地铁站枚举：起点侧、终点侧各最多取 3 个候选站（按直线距离最近） |
| `maxBusStopsPerSide=3` | 公交站枚举：起点侧、终点侧各先取最近 3 个候选站 |
| `EXPANDED_ORIGIN_BUS_STOPS=10` | 公交 0 换乘查不到时，起点侧扩大到最多 10 个候选站（同一页 POI 最近 25 个内，不额外翻页）；只对查到 0 换乘的站发骑行请求 |
| `MAX_TRUNCATE_STOPS=3` | 换乘截断时（公交第一辆 / 地铁最后一段）按到终点直线距离最多试 3 个候选站，首个骑行不超 `maxRideM` 的生效 |
| `MAX_EARLY_ALIGHT_STOPS=3` | 纯地铁 0 换乘提前下车省钱：原方案先查「上车站 → 原下车站」重算票价；再取 `viaStops` 最后 3 个中间站（提前 1~3 站）逐个查高德票价，低于原下车站基准且骑行不超 `maxRideM` 的全部生成 |
| `SAME_STATION_RADIUS_M=200.0` | 票价查询结果与提前下车站的坐标容差（站名对不上时按 200m 内视为同一站） |
| `rideSpeedKmh=15` | 「骑行速度」默认 15 km/h：骑行时长按此重算（不采信高德 6.6~8 km/h 的偏慢时长） |
| `maxRideCalls=24` | **单模式一遍**规划最多发 24 次骑行算路请求（`Session.fetchRide` 配额，请求结果在本遍内去重）；都查两遍各自 24 次（最多 48 次） |
| `topK=20` | 单遍最终最多返回 20 条方案；都查每边各取最多 20 条再合并（理论上限 40 条）。实际先按单遍过滤，且地铁侧有方案时公交只保留 0 换乘；仅无地铁方案时保留公交换乘 |
| 原始方案最优 **3 条** | 结果过滤：高德返回的原始基线（直达/换乘同一池，含打车替换版本）按排序只展示前 3 条 |
| 本地生成 0 换乘 | 截断（`*TransferThenRide`）、提前下车省钱（`metroEarlyAlightCheaper`）、站点枚举（`enumerate*`）、0 换乘基线的首末替换/插入产生的 `transfers==0` 方案全部保留，不受 3 条限制 |
| `BUS_FARE_PER_BOARDING_YUAN=2.0` | 截断后只剩公交时，按 2 元/段封顶重算票价 |
| `minTripM=500`（默认） | 缓存设置「太近不规划」：起终点直线距离小于 500m 直接提示步行，0 次调用 |
| `matchRadiusM=300`（默认） | 缓存设置「匹配半径」：起终点分别距缓存 ≤ 300m 才视为命中（两层缓存共用） |
| `walkTimeWeight=1.5` | 评分：步行每秒额外罚 1.5 秒（1 秒步行按 2.5 秒计） |
| `transferPenaltyS=600` | 评分：每次换乘罚 600 秒（只影响等效时间和标签，不影响默认总时长排序） |
| `farePenaltySPerYuan=18` | 评分：每 1 元票价罚 18 秒 |
| `rideRiskPenaltyS=120` | 评分：含骑行接驳额外罚 120 秒（不确定性罚时） |
| `directToleranceS=1200` | `preferDirect` 打开时才用：直达比最优慢超过 1200 秒则不再强推直达（默认关闭） |

### 四种基线 + 查询规则（App 固定都查，界面不显示方案类型）

| 基线 | strategy | 用在哪 | 作用 |
|---|---|---|---|
| 推荐 | 0 | 地铁 | 综合最优，首末是**步行段** → 骑行**替换** |
| **最少换乘** | **2** | 地铁 | 用户明确「不要换乘」，这条负责拿到直达方案 |
| 地铁图 | 6 | 地铁 | 纯地铁核心，无步行 → 骑行**插入**两端（两端需 150500 `poiId`） |
| **不乘地铁** | **5** | 公交 | 只要普通公交/电车方案，首末步行同样可换成骑行 |

- **App 固定「都查」**：首页参数卡片不再提供方案类型三选一；`RideSettings` 默认且保存/加载时强制 `transportMode = ALL`（旧版单查地铁/公交的最终结果缓存加载时过滤掉）。`TransportMode` 枚举保留给内部两遍、JS 门面和测试显式使用。
- **地铁侧**：请求 0/2（有 POI 时加 6），结果过滤掉「不含地铁的纯公交」方案；混合（地铁+公交）算地铁。没有干净直达时枚举周边地铁站。
- **公交侧**：请求 `strategy=5`，只保留不含地铁的纯公交方案；**无论有没有直达都枚举周边公交站**（见下）。
- **两遍都查**：同一份参数分别完整执行一遍「地铁规划」和「公交规划」（各自按单遍结果过滤规则输出）：
  两边各有自己的基线请求、站点枚举、骑行请求配额（各 24 次）和 `topK = 20`，互不消耗、互不挤占；
  任一边失败不影响另一边（两边都失败时优先返回地铁侧错误）；两遍串行执行。
- **公交合并规则（有地铁只展示一趟公交）**：
  - 若地铁侧有含地铁的方案：公交侧只保留 **0 换乘**方案（高德原始一趟公交直达、首辆公交截断出的「一趟公交 + 骑行」、公交站枚举拼出的「骑行 + 一趟公交」），隐藏公交换乘原始方案；
  - 若高德没有地铁方案（地铁侧无任何含地铁方案，或地铁侧失败只有公交结果）：保留公交换乘原始方案（最多 3 条），同时保留所有 0 换乘公交方案。
  - 合并后按总时长排序、去重，并重新计算 `RECOMMENDED` / `FASTEST` 等标签；合并后**不再二次截断**。
- **单遍结果过滤（地铁 / 公交两遍各自应用）**：规划过程完全不变（所有基线照旧做截断、枚举、替换），
  只在单遍输出阶段：
  - **高德原始基线整体**（不区分直达/换乘，含「打车 → 骑行」替换后的版本）按排序只保留**最优的 3 条**；
  - **本地生成的 0 换乘方案全部保留**（换乘截断、站点枚举、0 换乘基线的首末替换/插入），不占 3 条名额；
  - **本地生成的换乘变体不展示**（换乘基线的首末骑行替换版本等）。
- 默认不再比较「骑行是不是比步行快」，也不计取还车缓冲：步行达到「步行超过」且骑行不超过「骑行最远」就直接换骑行，原步行方案仍保留。

关键是**没有换乘方案 ≠ 没有直达方案**。`strategy=0` 按综合最优可能只给换乘线，
所以必须额外请求 `strategy=2`，否则「直达」根本不会出现在候选列表里。
公交同理：`strategy=0/2` 各 5 条可能全被地铁占满，必须单独请求 `strategy=5` 才能看到公交方案。

```
基线里有「干净直达」（0 换乘且无打车）？
  ├─ 有 → 只给这些直达基线做首末骑行替换，不枚举（省请求）
  └─ 没有 → ① 含打车的直达先做「打车 → 骑行」
             ② 再枚举站点，找其他线路的「骑行 + 直达地铁」
             └─ 枚举也没有 → 退化为给换乘基线做首末替换
```

> 判据必须是「**干净**直达」。如果只看 `transfers == 0`，高德返回的
> 「14 号线 + 打车」会把枚举短路掉，导致「4 号线 + 骑行」这类其他线路方案消失。

**站点枚举**是「骑到更合适的地铁站」的唯一途径：光在 `strategy=0` 给定的线路上换步行，
永远换不出「另一个站 + 直达线」。地铁站枚举只在**完全没有直达**时才触发，避免平时多花配额。

**公交站枚举**（`enumerateBusStops`）思路相同但目标不同：不要求一条直达终点，
而是「一趟公交 + 骑行接驳」：

```
终点侧（最多 3 个公交站，站到终点直线 600m ~ 骑行最远距离，默认 5km）
  查「起点 → 公交站 Q」strategy=5（不乘地铁），只留 transfers==0 && 含公交 && 无地铁
    → from = 方案实际下车站点（alightingPoint）
    → 骑行 from → 终点，append() 删掉末段步行并追加骑行
起点侧对称：先查最近 3 个站「公交站 P → 终点」同样条件，骑行 起点 → 上车站点，prepend()
  0 换乘查不到时：起点侧扩大到同一页 POI 内最多 10 个站再查一遍（不额外翻页）
    → 只对查到 0 换乘的站发骑行请求（支持「先骑行很远去坐一趟公交到终点」）
```

- 没有出入口的概念，骑行落点用公交站中心（`boardingPoint` / `alightingPoint` 自动回退）；
- **站点枚举范围跟随「骑行最远」（`maxRideM`）**，不再另设 2.5km 固定上限：
  POI 搜索半径 = `maxRideM`（钳制到 50km，高德接口上限），直线距离过滤也是 `600m ~ maxRideM`；
  实际骑行路径仍由 `toRideLeg` 的 `maxRideM` 把关（路径比直线长，可能被拒是正常的）；
  地铁站枚举与公交站枚举共用这一规则；
- 1 换乘公交会被 `transfers == 0` 过滤掉；
- 即使基线已有直达也会枚举，因为用户可能正想要「公交到最近站 + 骑行」；
- 受「站点枚举」开关控制，关掉后不查公交站（也不再扩大起点侧候选）。

**第一辆公交 + 骑行**（`firstTransitThenRide`，公交模式、优先于公交站枚举）：
换乘公交基线只坐第一辆公交，**在这段公交经过的站点里挑离终点最近的**下车，再骑行到终点：

```
原方案：步行 → 公交A（从上车站经 近站/次近站 → 换乘站）→ 步行 → 公交B → 步行
截断：  步行 → 公交A（到离终点最近的中间站下车）→ 骑行（该站 → 终点）
```

- 候选下车站 = 第一段公交的 `viaStops + to`（不含上车站），按到终点的直线距离升序，
  最多试 3 个，第一个骑行距离不超过「骑行最远」的被选中（最近站骑行绕路超限会自动试下一个）；
- 在中间站下车时，构造新的 `TransitLeg`：`to` 改为该站、`viaStops` 截到它之前、
  `stationCount` 随之变少，时长/距离按乘坐站数比例缩放（高德不给中间站耗时）；
- 局限：换乘站**之后**的站点不在该方案数据里，无法参与选择；
- 不走「步行超过」阈值（和地铁站枚举一样直接拼接）；
- 截断后首段步行 ≥ 阈值时还会生成「骑行 → 公交A → 骑行」；
- 换乘公交基线只留第一辆公交 + 骑行，生成的 0 换乘方案保留；原始公交换乘方案在有地铁方案时隐藏，只有高德没有地铁方案（只有公交）时才保留（仍服从原始方案最优 3 条）；截断方案 `transfers == 0`，会打上 `DIRECT` 标签；
- 高德只给整条方案的 `cost.transit_fee`（两条公交 4 元），没有单段票价：
  截断后只剩公交段时按 **2 元/段封顶** 重算（4 元 → 2 元，原本更低则保留），
  仍含地铁段时保留原总价（地铁换乘截断会单独查区间票价，见下一节）；
- 一次公交规划的请求顺序：基线 `strategy=5` → 截断骑行 → 公交站枚举算路与骑行 → 常规首末替换。

**地铁换乘截断**（`metroTransferThenRide`，地铁模式、先于站点枚举、不依赖「干净直达」）：

```
原方案：步行 → 地铁4号线 → 步行 → 公交 → 步行
截断：  步行 → 地铁4号线（到上海体育馆下车）→ 骑行（上海体育馆 → 终点）
```

- 在方案里**最后一个地铁段**截断，丢掉后面的换乘公交/步行，直接骑行到终点；
- 候选截断站 = 该地铁段的 `viaStops`（中间站）+ 原下车站，按到终点的**直线距离升序**，过滤掉直线已超「骑行最远」的站，**最多试 3 站**（`MAX_TRUNCATE_STOPS`）；第一个实际骑行不超上限的站被选中，超限/失败就试下一站；
- 在中间站提前下车时用 `cutTransitAt` 截短 `TransitLeg`（`to` 改为该站、`viaStops` 截到它之前、时长/距离按乘坐站数比例缩放、出站口置空）；中间站没有出站口，骑行从站中心出发，原下车站仍优先用 `alightingExit`；
- 换乘站**之后**的站点不在本方案数据里，无法参与选择；
- 只有地铁段之后还存在换乘乘车段（`TransitLeg`）时才触发；地铁后只剩步行时交给常规末段替换；
- 即使已有干净直达（`cleanDirect` 非空，不再枚举地铁站）也会执行，避免「地铁 + 换乘公交」基线被整条跳过；都查模式下由独立的地铁那一遍执行，不会被公交结果影响；
- 原换乘方案保留为候选，最终展示服从结果过滤规则（高德原始方案整体最多 3 条；都查的每一遍同样过滤后再合并）；截断后首段步行 ≥ 阈值时再生成「骑行 → 地铁 → 骑行」；
- 票价：截断后如果 `kept` 里**只有一段地铁、没有其他公交/火车/打车**，用高德查「该地铁上车站 → 截断下车站」的纯地铁票价（`strategy=2`、`alternatives=2`，复用 `Session` 的票价查询缓存），查到且 > 0 就用它替换 `fareYuan`；查询失败、或 `kept` 里还有别的乘车段时回退 `truncatedFare` 原总价。这样「地铁 5 元 + 公交 2 元」的换乘方案截成「地铁 + 骑行」后显示 5 元，而不是 7 元。

**地铁提前下车省钱**（`metroEarlyAlightCheaper`，地铁模式、紧接换乘截断之后）：

```
原方案：步行 → 地铁2号线（到原下车站）→ 步行       票价 4 元（高德原 transit_fee 可能不准）
重算后：步行 → 地铁2号线（到原下车站）→ 步行       票价 4 元（查「上车站 → 原下车站」）
省钱：  步行 → 地铁2号线（提前一站下车）→ 骑行     票价 3 元（查「上车站 → 提前下车站」）
```

- 只处理**纯地铁 0 换乘**基线：`transfers == 0`、含地铁、不含公交/火车/打车、整条方案只有**一段地铁**。
  此时整条方案票价就是该段地铁票价；含公交换乘的方案拆不出单段票价，不处理；
- **原方案票价先用「上车站 → 原下车站」重算**（`revalueMetroBaselineFares`，在 `variants` 初始化之前执行）：
  查询 `strategy=2` 最少换乘、`alternatives=2`，只接受 0 换乘、单段地铁、同一线路（优先 `lineId`，
  缺失时比去掉方向括号的线路名）、终点站匹配（站名相同或坐标 ≤ 200m）的方案，多个匹配取最低 `transit_fee`；
  查询成功且票价 > 0 时用查询值替换原方案 `fareYuan`（原方案的首末替换变体也随之使用新票价）；
  查询失败/无匹配/票价 ≤ 0 时保留高德原 `transit_fee`；
- 提前下车方案以**重算后的原下车站票价为基准**：原下车站基准查不到就不生成提前下车方案，
  避免拿不可靠的基准判断「更便宜」；
- 候选站 = 该段地铁 `viaStops` 的**最后 3 个中间站**（= 提前 1~3 站，不含原下车站，`MAX_EARLY_ALIGHT_STOPS`），
  按到终点的**直线距离升序**；直线已超「骑行最远」（`maxRideM`）的站直接跳过，不查票价也不发骑行请求；
- 每个候选调高德公交算路查询「**上车站 → 提前下车站**」（`strategy=2`、`alternatives=2`），匹配规则同上；
- **不再估算票价**：提前站查询结果严格低于原下车站基准票价才发骑行请求；骑行实际距离仍由 `toRideLeg` 的 `maxRideM` 把关；
- 截断用 `cutTransitAt`（保留上车站到提前下车站的地铁段，时长/距离按乘坐站数比例缩放），
  丢掉地铁后的步行段，追加骑行段；首段步行 ≥ 阈值时再生成「骑行 → 地铁 → 骑行」；
- 与换乘截断不同，这里**不提前返回**：每个候选都会查票价，多个提前站都更便宜时全部生成；
  方案 `transfers == 0`，按现有过滤规则全部保留，不占「高德原始方案最优 3 条」名额；
- 请求量：每个纯地铁 0 换乘基线最多 1 次原下车站基准 + 3 次提前站票价 = 4 次公交算路（原站失败则不再查提前站），
  骑行请求只对更便宜的站发（最多 3 次）；`Session` 内按起终点坐标缓存票价查询，同一起终点不重复请求；
  公交算路不占 `maxRideCalls = 24` 的骑行额度，`AmapApi` 的 250ms 节流照常生效；
  票价查询走 `CachingRouteDataSource` 写入原始数据快照，后续重算可复用；
  旧最终结果缓存不会自动包含新方案，需要刷新一次重新规划。

每条基线生成 3 个变体（START / END / START+END），加上原样共 4 条候选。
地铁模式请求 0 和 2，所以 `transitCalls` 至少是 `[0, 2]`，有 poiId 时是 `[0, 2, 6]`；
公交模式请求 `[5]`（不乘地铁），只保留不含地铁的纯公交方案，再叠加公交站枚举的算路；
都查模式串行跑两遍：先地铁遍请求 `0/2`（有 poiId 时加 6），再公交遍请求 `5`，最后合并。

### 阈值与调试开关

首页「骑行参数」卡片（默认折叠，`SharedPreferences` 持久化，改完要重新点「查路线」才生效），
控件统一用 `ComposeWidgets` 的胶囊分段选择器（`:widgets-segmented-widgettheme`）：

| 参数 | 默认 | 防呆范围 | 说明 |
|---|---|---|---|
| 方案类型（`transportMode`） | 都查（固定） | 不显示切换 | 参数卡片不再显示此项；`RideSettings` 默认且强制 `ALL`，旧版单查缓存不再命中。都查=地铁、公交各跑一遍并按规则过滤；有地铁时公交只展示 0 换乘（含首辆公交截断），无地铁时保留公交换乘方案 |
| 步行超过（`minWalkToReplaceM`） | 800 米 | 0 ~ 100 km | 步行短于它就不换骑行；开关关掉时不拦截 |
| 骑行最远（`maxRideM`） | 5.0 公里 | 0.1 ~ 100 km | 骑行接驳上限，也是「打车换骑行」唯一的边界；同时决定站点枚举的搜索半径与最远距离；开关关掉时不限制 |
| 骑行速度（`rideSpeedKmh`） | 15 km/h | 1 ~ 60 | 按此估算骑行时长；开关关掉时改用高德返回的 `duration` |
| 站点枚举（`stationEnumEnabled`） | 开 | 开 / 关 | 关掉后不枚举站点（地铁模式不查周边地铁站，公交模式不查公交站；都查时两遍都不枚举） |

- 每项右侧是两项分段控件「开 / 关」；**关掉只是本次查询不参与该判断**，数值仍保留、可继续修改。
- 首末步行/插入场景**不再比较「骑行 vs 步行谁更快」**，也不再计取还车缓冲：
  只要超过「步行超过」阈值且骑行距离不超过「骑行最远」，就一定会生成骑行变体（原步行方案仍保留）。
- 界面里「步行超过」用**米**、「骑行最远」用**公里**（一位小数），内部统一按米存。
  点数字可直接键入，不用滑块，不设业务上限（只有 100km 的防呆钳制）。
- **`rideSpeedKmh` 为什么要自己算**：实测高德按 6.6~8 km/h 给骑行时长，
  3~5km 的接驳会算出 40+ 分钟，导致「地铁 + 骑行」永远输给换乘。
  真实城市骑行约 12~15 km/h，统一按用户设定值估算（距离为 0 时才退回 API 值）。

其余是算法内部固定值，不暴露给用户：

- **`busAlternatives = 10`**：公交「不乘地铁」基线返回条数（文档上限 10），候选多一点便于本地筛 0 换乘。
- **`maxBusStopsPerSide = 3`**（与 `maxStationsPerSide = 3`）：每侧先枚举的最近站点数；范围由 `maxRideM` 决定。公交 0 换乘查不到时起点侧扩大到 **`EXPANDED_ORIGIN_BUS_STOPS = 10`**（同一页 POI 最近 25 站内，不翻页；只对查到 0 换乘的站发骑行请求）。
- **结果排序**：固定按总时长升序（`durationS` 升序，相同再比 `equivalentSeconds`），不提供额外排序切换；`骑行最远` 始终只是上限，不追求接近上限。
- **`minRideToStationM = 600`**：站点枚举的直线距离下限，太近不值得骑。
- **`baseAlternatives = 5`**：**别设太小**。实测「14 号线 + 打车」这种直达方案
  可能排在第 4、5 位，只取 3 条就会漏掉，导致「明明有直达却查不出来」。
  `AlternativeRoute` 是同一个请求的参数，加条数**不增加调用次数**。
- **`replaceTaxiWithRide = true`**：高德常把「地铁 + 打车」当 0 换乘方案返回。
  打车段一律换成骑行，并**从总票价里扣掉车费**（¥21 → ¥6）。
  唯一边界是用户设的 `maxRideM`：超过就换不了，这条方案随打车方案一起消失。
- **`excludeTaxiRoutes = true`**：替换之后**仍然含打车的方案直接剔除**，不进结果列表。
  顺序很关键：先替换、后剔除。反过来先把「14 号线 + 打车」整条丢掉，
  「14 号线 + 骑行」这个最优组合也就没了。
- **`maxRideCalls = 24`**：单模式一次规划最多发几个骑行请求，防配额被打爆；都查拆成地铁、公交两遍各自独立规划，各有一份额度（最多 2 × 24 次），一边不会把另一边的额度吃光。
- **替换场景先用步行距离卡阈值**，**插入场景用直线距离预判**，
  两者都在发请求**之前**判断，省掉注定失败的调用。

### 排序与展示（全部列出，用户自选）

- **默认按时长升序**，单模式 `topK = 20`，把所有可行方案都列出来，由用户自己挑；都查时两边各取 20 条后合并（最多 40 条），不再二次截断。
- **单遍结果过滤**：高德原始方案整体（直达/换乘同一池，含打车替换为骑行后的版本）按总时长排序只保留最优的 3 条；本地生成的 0 换乘方案（截断、提前下车省钱、枚举、首末替换产生的）全部保留；本地生成的换乘变体不展示。都查的地铁、公交两遍各自过滤后，再按「有地铁方案时隐藏公交换乘」规则合并。
- `preferDirect = false`（默认）：不强制直达优先。
  打开后才会「直达优先 + 含打车排最后」，适合「绝不换乘」的场景。
- 列表页有 **「全部 / 只看直达」** 筛选，**默认全部**。
- `transferPenaltyS = 600`：换乘罚 10 分钟（只影响等效时间/推荐标签，不影响默认排序）。
- `rideRiskPenaltyS = 120`：骑行接驳的风险罚时。

> 实测发现：高德会把「地铁 + 打车」算成 0 换乘。这种方案**不算直达**
> （`DIRECT` 要求 0 换乘、有乘车段、且无 `TaxiLeg`）。
>
> 默认 `excludeTaxiRoutes = true`：先把它替换成骑行，**仍然含打车的方案直接不进结果**。
> 只有显式关掉这个开关时，打车方案才会出现，并打上 `HAS_TAXI`（含打车）角标。
>
> 角标顺序固定为：推荐 → 含打车 → 直达 → 最快 → 少走路 → 少换乘 → 最省。

### 端点选择

骑行终点优先用**地铁出入口**（`TransitLeg.boardingEntrance`，来自 `departure_stop.entrance`），
没有才退回站中心；下车端同理用 `alightingExit`。
出入口比站中心准，实测两者能差 300m+。

### 评分与标签

```
等效时间 = 总时长
         + 步行秒 × walkTimeWeight(1.5)   // 步行 1 秒总共按 2.5 秒算
         + 换乘次数 × 600s
         + 票价(元) × 18s
         + 有骑行接驳 ? 120s : 0
```

排序后去重（**去重要在 `take(topK)` 之前**，否则重复项挤占名额）；地铁/公交两遍各自再按「高德原始方案整体最优 3 条 + 本地生成的 0 换乘全部保留」过滤，`take(topK)` 后打标签；都查合并前若地铁侧有含地铁方案，则公交侧只留 `transfers == 0`；最后合并、按总时长重新排序并重算标签：

| 标签 | 规则 |
|---|---|
| `RECOMMENDED` | 固定给 `routes[0]`（默认排序下就是最快的那条） |
| `DIRECT` | 0 换乘、有乘车段、**且无打车段**（纯步行或含打车都不算） |
| `HAS_TAXI` | 含打车段。本应用主力是地铁+骑行，打车只作备选，必须显式标出 |
| `FASTEST` | 时长最短，**并列都打** |
| `LEAST_WALK` | 步行距离最少，并列都打 |
| `FEWEST_TRANSFER` | 换乘最少，并列都打 |
| `CHEAPEST` | 票价最低，并列都打 |

> `RECOMMENDED` 是必须的：四个维度的最优可能全被同一条占掉，
> 其余卡片会一个角标都没有（列表页出现「裸卡片」）。
> 后几条在所有维度都不占优时**没有标签是正常的**，它们只是普通备选。

### 去重键

```
乘车段 → 'T' + lineId + ':' + 上车站id + '-' + 下车站id
火车段 → 'R' + 车次
步行段 → 'W' + 距离/50      // 50m 分桶
骑行段 → 'B' + 距离/50
```

步行与骑行的首字符不同，所以同一条基线的步行版与骑行版**不会**被误判为重复。

### 真实网络结果

**人民广场 → 虹桥火车站**（有直达）：

```
基线=3 方案=5 骑行请求=2 变体=2 跳过=4
基线   2918s  等效 4541.0s
骑行   2576s  等效 2954.0s      ← 等效时间降 1587s（约 26 分钟）
首条：直达（地铁2号线），带 DIRECT 标签
地铁段：首班 0537 末班 2330
```

**上海南站 → 五角场**（实测 0/2 两种策略都只有换乘，无直达）：

```
基线=2 方案=2 骑行请求=0 变体=0 跳过=6
1换乘 3615s 等效 5758.5  标签[RECOMMENDED, FASTEST, FEWEST_TRANSFER, CHEAPEST]
2换乘 4743s 等效 7174.5  标签[LEAST_WALK]
```

站点枚举查过了但没有直达线可达（上海南站 2.5km 内没有 10 号线），
于是退化为换乘方案，且**不硬塞 DIRECT 标签**——这条线路物理上就没法不换乘。

**大地保险大厦 → 久华佳苑**（用户实测反馈的线路）：

```
基线=3 方案=5 骑行请求=4 变体=4 跳过=0
1换乘 4465s（74 分钟）等效 7598.5  [RECOMMENDED, LEAST_WALK]   ← 最快
1换乘 4189s          等效 7670.5
1换乘 4066s（68 分钟）等效 7678.0  [FASTEST]
0换乘 5028s（84 分钟）等效 8970.0  [DIRECT, ...]              ← 不换乘，慢 10 分钟
0换乘 5690s          等效 10577.0 [DIRECT, ...]
```

这条线路的关键发现：

1. 高德 `strategy=0` 里那个「0 换乘」是 **地铁 14 号线 → 中宁路 → 打车 3.5km**，
   不是纯地铁。旧版把它当直达展示，还会让「地铁+骑行」算出来 91 分钟。
2. 改成「不采信 API 骑行时长、按 15km/h 估算」+ 「打车段一律换成骑行」之后，
   直达+骑行降到 84 分钟，比换乘慢 10 分钟——**物理上不换乘就是要多花时间**。
3. 列表页**默认「全部」、按时长升序**，所以第一眼看到的是 74 分钟的换乘方案；
   想看「14 号线 + 骑行」可以点「只看直达」。

### 跑测试

```powershell
cd YiTang
.\gradlew.bat :app:testFullDebugUnitTest                          # full flavor 252 个全跑（含 17 个真实网络集成测试）
.\gradlew.bat :app:testLiteDebugUnitTest                          # lite flavor 同样 252 个
.\gradlew.bat :app:testFullDebugUnitTest "-Pskip.integration=true"  # 235 个离线单测，不耗配额（lite 同理）
.\gradlew.bat :shared:jvmTest                                 # 共享层 JVM 16 个
.\gradlew.bat :shared:jsNodeTest                              # 共享层 JS/Node 18 个（系统 Node + npm）
.\gradlew.bat :shared:jsNodeProductionLibraryDistribution     # 生成小程序可用的 JS 包 + d.ts
```

两个 `*IntegrationTest` 读 `local.properties` 的 `amap.web.key`，
没 key 时 `assume` 自动跳过；`-Pskip.integration=true` 则由 `app/build.gradle.kts`
转发成系统属性，测试侧 `Assume.assumeFalse` 直接跳过（结果里显示 skipped=17）。
`--tests` 过滤若报 "No tests found"，先单独跑一次全量让 Gradle 重新编译测试代码。

## 已完成：阶段 4 — UI

```
app/src/main/java/org/caojun/yitang/
├── MainActivity.kt            入口：隐私弹窗（仅 full）→ PlanController → 首页/列表/自检切换
├── ui/
│   ├── HomeScreen.kt          起终点卡片（一键对调）、骑行参数卡片、查路线
│   ├── RoutesScreen.kt        方案列表：卡片展开单选、全部/只看直达筛选
│   ├── RouteLegDetails.kt     分段详情（线路、上下车站、出入口、乘几站、首末班、中间站）
│   ├── RouteVisuals.kt        分段配色 + 线路胶囊提取 + 时长/距离/标签的资源化格式化
│   ├── RideSettingsCard.kt    骑行参数：开关 + 数字输入
│   ├── PlanController.kt      状态与编排：搜索、规划、错误文案、参数注入
│   ├── SetupScreen.kt         Key 自检（按 AMAP_SDK_ENABLED 隐藏 Android Key 相关项）
│   └── PrivacyDialog.kt       首次启动隐私同意（仅 full）
app/src/full/...                 AmapLocationProvider / RouteMapView / MapSection / AmapSdkBridge
app/src/lite/...                 系统定位 / 静态地图底图 + Canvas 叠加 / 占位 / 空桥接
app/src/test/java/org/caojun/yitang/
├── LegDetailTest.kt           8 个（分段结构：站数、首末班、中间站、票价）
├── RouteVisualsTest.kt        14 个（HHMM / 票价 / 交通工具类型 / 线路胶囊精简与折行）
└── MapPointTest.kt            8 个（换乘点提取、分段衔接点）
├── PlanCacheTest.kt           14 个（命中/半径/参数隔离/分组/清空/put 替换/按 id 删除/删空分组消失/缓存设置/removeMatching/entryById）
├── RawCacheReuseTest.kt       4 个（原始快照跨模式重放、只补缺失请求、改速度本地重算、单查换乘仍限 3 条）
└── PlanCacheCodecTest.kt      3 个（缓存 JSON 往返、多条目、损坏容错）
```

### 界面要点

- **首页布局**：起终点卡片、城市行、「查路线」按钮固定在上方；下方「一趟的特点」和「骑行参数」在独立滚动区里，两张卡片都默认收起、点标题展开，展开后不会把按钮顶出屏幕。
- **当前城市**：默认上海市（021），`CityStore` 持久化；首页城市行可点击「修改」，
  弹窗支持按城市名搜索（高德 `v3/config/district` 取 citycode）或「使用当前位置」自动识别；
  选点用当前位置时也会把定位到的城市写回当前城市，之后 POI 搜索与算路 city1/city2 都用新 citycode。
- **起终点一键对调**：分割线整条在左、按钮压在右端，两者放在同一个 30dp 高的 `Box` 里
  分别 `Center` / `CenterEnd` 对齐，所以按钮圆心永远落在分割线上，起点地名换行也不偏。
- **方案地图与换乘点**：路线列表上方不再放大块全程地图，而是把当前选中方案的小地图放在标题栏右侧
  （宽度约 96dp、高度与标题栏一致），点击直接全屏 `RouteMapView`；展开详情时自动把卡片滚到列表顶部；
  小地图按 6dp 边距 `fitBounds`（全屏地图默认 40dp），避免固定 120px 边距把路线缩成一小块；
  小地图关闭地图手势（`interactive = false`）并在最上层盖透明点击层，点击直接进全屏；
  方案页标题下方不再放换乘点文字胶囊（原「换乘 ×× ▸」一排已移除，`transferPoints` 仅保留给单测）；
  换乘位置改由展开详情后各段（步行/骑行、地铁/公交）之间的分界线右端圆形地图按钮打开：
  点后按该衔接点（前段终点/出站口，回退后段起点/上车站）打开全屏 `PointMapView`
  （以换乘点为中心 zoom≈17.5，画出整条路线并标记），关闭即销毁 MapView；
  full 版不做静态地图缩略图，不占静态地图配额（lite 版没有高德 Android SDK，改用静态地图底图 + Canvas 叠加，图片缓存在内存与 `cacheDir/static_maps`，上限约 32MB）。
- **方案卡片**：默认全部列出、按时长升序；点卡片展开详情，**同时只展开一条**；
  折叠时用**逐条线路胶囊**显示方案内所有乘车线路（按 legs 顺序去重），每枚胶囊是「类型图标 + 精简线路号」：
  地铁显示 `2`、`4外圈`、`4内圈`、`11`（去掉「地铁 / 轨道交通」前缀和「号线」，保留内圈/外圈），
  公交显示 `123`、`71`、`71区间`、`浦东62`（去掉「公交」前缀与「路」字，保留路后的「区间」和地名前缀；
  「隧道六线」这类无「路」字的原样保留），火车显示车次 `G7024`，纯步行/纯骑行回退「步行」。
  线路号由高德 `lineName` 去掉方向括号后按上述规则精简（`routeLineBadges`），线路名为空时回退显示「地铁 / 公交 / 火车」；
  带地铁蓝/公交红/火车紫/步行灰配色与矢量图标（通用图形，不是各地运营方商标）。
  原先单一的「地铁 / 公交 / 地铁+公交」整体徽章已移除；线路胶囊优先放在首行票价左边（即原先徽章的位置），
  首行放不下时整组换到时长/票价下方一行并按整行宽度自动折行（`badgeRows` 贪心分行）。
  `RouteHeader` 自定义布局中左侧、票价、每枚胶囊都是独立子节点且各只测量一次，避免列表预取重测时触发
  「measure() may not be called multiple times on the same Measurable」崩溃。中间站默认收起，点「中间站 N」再展开。
- **长按分享路线卡片**：长按任意卡片（同时设为选中）→ 离屏渲染选中蓝色圆角卡片的**完整长图**
  （固定展开详情并展开所有中间站，不受屏幕高度限制；隐藏「收起/展开」文字与段间地图按钮）→
  保存到 `cacheDir/share/route_*.png`，经 `FileProvider`（`res/xml/file_paths.xml`）调起系统分享；
  生成期间显示 loading 遮罩，失败提示，只保留最新一张分享图。
- **详情文本**：不推断方向，只显示线路名、上/下车站、出入口、乘坐站数、首末班、票价、时长。
- **错误提示分流**：`AmapResult.Err.kind`（`AmapErrorKind`）分成 KEY / QUOTA / RATE_LIMIT / NETWORK / MALFORMED / OTHER，各给一句中文提示；QPS 重试与 UI 分支共用同一套判断。
- **文案全部在 `res/values/strings.xml`**（188 条，按页面分组），代码里不写界面字面量。
  唯一保留的中文是 `Vehicle` 枚举的 `aliases`（`地铁`/`轨道`/`公交`…），
  它是高德 `busline.type` 的原始协议值，属于数据判定而不是文案，挪进资源会失效。
- **骑行参数**：`SharedPreferences` 持久化，方案类型固定都查、结果固定按时长排序，均不显示切换；默认 800 米 / 5.0 公里 / 15 km/h，
  所有开关默认开启；每个控件下方有一行灰色小字，随当前状态与数值说明影响；
  改完参数要重新点「查路线」才生效（不做自动重算，省配额）。
- **骑行参数 / 缓存设置共用组件**：卡片壳、开关、数字行、弹窗与下方小字集中在 `ui/settings/SettingsKit.kt`，
  骑行参数卡片与缓存设置卡片复用同一套样式。
- **两层缓存**：标题栏「缓存」进入缓存页（release 也显示）；设置包括启用缓存、太近不规划（默认 500 米）、
  匹配半径（默认 300 米），每个控件下同样有开/关说明；关闭「启用缓存」后不读也不写两层缓存。
  1. **最终结果缓存**（`filesDir/plan_cache.json`，永久、无条数上限，只在成功结果时写入）：按完整 `RideSettings` 隔离，
     只有起终点都在匹配半径内且参数完全一致才命中；方案类型固定都查，加载时过滤掉旧版单查地铁/公交条目；
     缓存页按参数分组展示（一行跑马灯摘要 + 下拉切换，摘要不含方案类型），
     点某条进入只读方案页（复用 `RoutesScreen`，不请求高德）；起终点距离小于「太近不规划」时直接提示步行、0 次调用。
  2. **原始数据缓存**（`filesDir/raw_plan_cache.json`，永久、无条数上限）：按起终点（同匹配半径）存高德原始成功响应
     （含空列表），不依赖骑行参数：
     - 公交算路按 起终点 + `strategy` + `alternatives` 存；
     - 骑行算路按 `from → to` 存；
     - 周边站点 POI 按中心点 + 类型（地铁/公交）+ offset 存，带覆盖半径：请求半径 ≤ 已缓存半径时直接复用，
       只有请求更大半径才重新请求；失败响应不缓存，下次仍会重试。
  - **命中顺序**：先查当前 `RideSettings` 的最终结果缓存；未命中时有同起终点原始快照就用 `CachingRouteDataSource` 重放规划，
    已有请求全部本地复用，只对缺失请求（例如已查地铁后改查都查时缺的公交 `strategy=5`、公交站 POI）访问高德并回写快照，
    算出的最终结果再写入最终结果缓存。切换参数可能有缺失请求则只补缺失；改骑行速度/步行阈值等纯本地重算；
    只有确实一个请求都没发时才算缓存命中，顶部显示「使用缓存结果」。
  - 方案页标题栏删除按钮（仅当前结果对应缓存时显示）：二次确认后删除当前路线那条最终结果缓存并落盘，
    同时删除匹配的原始数据快照（其它参数分组已有结果不受影响），屏幕结果保留、不再显示「使用缓存结果」；
    该骑行参数下记录删空后分组自然消失。删除按钮右边是刷新按钮：二次确认后跳过两层缓存强制重新请求高德，
    成功后替换匹配的原始快照、清理同起终点旧最终结果缓存并写入新结果；刷新失败保留旧缓存。
  - 缓存页「清空缓存」同时清空最终结果缓存和原始数据缓存；原始数据缓存不单独在缓存页展示条目。
- **控件复用**：`settings.gradle.kts` include 了 `ComposeWidgets` 的 `:widgets-theme`、
  `:widgets-segmented-common`、`:widgets-segmented-widgettheme`，`MixedTheme` 里包一层 `WidgetTheme`；
  每项参数的「开/关」都用胶囊分段选择器 `SegmentedControl`；方案类型已固定都查、结果固定按时长排序，均不再显示。
  都查会分别跑一遍地铁和公交再合并：有地铁方案时公交只保留 0 换乘方案（首辆公交截断 + 骑行 / 公交站枚举 / 高德一趟直达），无地铁方案时才保留公交换乘方案。
  公交查询请求 strategy=5（不乘地铁），并枚举终点/起点周边公交站（POI 150700）：终点侧最近 3 站；起点侧最近 3 站，0 换乘查不到时扩大到同一页最多 10 站（支持先骑行较远去坐一趟公交）。
  两遍各自按「高德原始方案整体最多保留 3 条 + 本地生成 0 换乘全部保留」过滤后合并，按总时长排序。
  纯地铁 0 换乘方案先用高德「上车站 → 原下车站」重算原方案票价，再用「上车站 → 提前下车站」的查询票价找「少坐 1~3 站更便宜」的变体：提前站票价低于原下车站基准且骑行不超最远距离才生成，全部保留（不占原始方案 3 条名额）。

## 下一步：阶段 5 — 分段导航

1. ~~**Web API 客户端**（`data/`）~~ ✅ 见「阶段 2」
2. ~~**混合方案生成**（`domain/`）~~ ✅ 见「阶段 3」
3. ~~**阶段 4：UI**（`ui/`）~~ ✅ 见上
4. **阶段 5：分段导航**（`nav/`）
   - 状态机：`Navigating(leg) → TransitBoarding → OnTransit → Alighting → Navigating(next)`
   - 骑行/步行：点到折线投影算进度与剩余距离，偏航 > 200m 持续 3 次则重算该段
   - 地铁段：乘车卡片 + 地理围栏到站提醒 + 手动「我已上车/我已到站」按钮
   - `TransitLeg.stationCount` / `firstTrainTime` / `lastTrainTime` 已在解析层备好
   - TTS 用系统 `TextToSpeech`，不引第三方
   - 通知权限到这一步再从 Manifest 声明转为运行时申请
