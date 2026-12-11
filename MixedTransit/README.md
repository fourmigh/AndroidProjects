# 混行 MixedTransit

> 同城混合出行规划 App：**地铁/公交 + 首末段骑行**，一个 App 里查出多模式路线并分段导航。
>
> 高德开放平台只提供「单模式」算路接口（驾车 / 公交 / 步行 / 骑行各算各的），
> 没有现成的「地铁+骑行」联合算路接口，所以本项目的**核心价值在自己拼方案**：

```
transit(O, D)                     高德公交算路，自带首末段步行
  ├─ 首段步行 O → 上车站   ──替换──► ride(O, 地铁站出入口)
  ├─ 末段步行 下车站 → D   ──替换──► ride(地铁站出入口, D)
  └─ 生成 4 个变体 → 按等效时间评分 → 去重 → 返回 3~5 条方案
```

| 阶段 | 状态 |
|---|---|
| 1. 高德 Key 申请与配置自检 | ✅ 当前版本（本 README 主题） |
| 2. Web API 客户端 + 公交/骑行响应解析 | ⬜ |
| 3. 混合方案生成、替换规则、评分、去重 | ⬜ |
| 4. 起终点选择 / 方案列表 / 地图分段渲染 | ⬜ |
| 5. 分段导航（骑行步行轻量导航 + 地铁乘车引导） | ⬜ |

技术栈：Kotlin + Compose，版本与工作区 `QuotaMonitor` 对齐
（AGP 9.4.1 / Kotlin 2.2.10 / compileSdk 37 / minSdk 26 / Compose BOM 2026.09），
签名复用 `keystore/shared.p12`，只打包 `arm64-v8a`。

---

# 一、去哪个网页申请什么

## 0. 一张表总览

| # | 去哪 | 做什么 | 产出 | 填到哪 |
|---|---|---|---|---|
| 1 | [lbs.amap.com](https://lbs.amap.com/) → 右上「注册」 | 注册高德开放平台账号（支持手机号 / 淘宝 / 支付宝） | 账号 | — |
| 2 | [console.amap.com/dev/user/permission](https://console.amap.com/dev/user/permission) | **个人开发者实名认证**（未认证时创建 Key 会被拦） | 认证状态 | — |
| 3 | [console.amap.com/dev/key/app](https://console.amap.com/dev/key/app) →「创建新应用」 | 建一个应用，名字填 `混行` | 应用容器 | — |
| 4 | 同上 →「添加 Key」，服务选 **Web服务** | 申请 **Web 服务 Key** | 32 位 Key | `local.properties` → `amap.web.key` |
| 5 | 同上 →「添加 Key」，服务选 **Android平台SDK** | 申请 **Android 平台 Key**（要填 SHA1 + 包名） | 32 位 Key | `local.properties` → `amap.android.key` |
| 6 | 本机 keytool（命令见下） | 取签名证书 SHA1 | SHA1 | 申请 Android Key 时填入 |

**为什么是两个 Key**：Web 服务 Key 走 HTTP 接口（算路、POI、逆地理），按服务类型区分；
Android Key 绑定「包名 + SHA1」给 SDK 用（地图、定位、搜索）。两者不能混用，
用错会报 `INVALID_USER_SCODE` 或 `USERKEY_PLAT_NOMATCH`。

> 高德规定 **1 个 Key 只能用于 1 个应用**。本工程包名固定为 `org.caojun.mixedtransit`，
> 如果之后拆多个 App，要为每个包名单独建 Key。

## 1. 注册账号

打开 <https://lbs.amap.com/>，右上角「注册」，用手机号注册即可。

## 2. 个人开发者实名认证（容易被漏掉）

<https://console.amap.com/dev/user/permission>

未认证时，控制台创建 Key 会提示需要先认证。个人实名认证走支付宝 / 人脸，
几分钟能完成。认证后个人开发者可以拿到各接口的免费日配额（配额在
[控制台-流量分析-配额管理](https://console.amap.com/dev/flow/manage) 查看）。

## 3. 创建应用

<https://console.amap.com/dev/key/app> → 左上「创建新应用」→ 应用名填 **混行** → 提交。

## 4. 申请 Web 服务 Key

同一页面，应用右侧「添加 Key」：

- **Key 名称**：`mixedtransit-web`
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

## 5. 申请 Android 平台 Key

同页面再次「添加 Key」：

- **Key 名称**：`mixedtransit-android`
- **服务平台**：选 **Android平台SDK**
- **Package**：`org.caojun.mixedtransit`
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
`MixedTransit/local.properties`（没有就新建），追加两行：

```properties
sdk.dir=E\:\\Android\\Sdk

amap.web.key=你的Web服务Key
amap.android.key=你的Android平台Key
```

`app/build.gradle.kts` 会读取它们：

- `amap.android.key` → 通过 `manifestPlaceholders` 注入
  `AndroidManifest.xml` 的 `<meta-data android:name="com.amap.api.v2.apikey">`
- `amap.web.key` → 注入 `BuildConfig.AMAP_WEB_KEY`

> 换机器或重新 clone 后 `local.properties` 不在，要重新填一遍（这是预期行为）。

---

# 二、验证 Key 是否申请对了

```powershell
cd MixedTransit
.\gradlew.bat :app:assembleDebug
```

安装到 arm64 真机后打开「混行」，首页会显示四行自检状态：

| 自检项 | 通过标准 |
|---|---|
| Web 服务 Key | 绿点 `OK` |
| Android 平台 Key | 绿点 `OK` |
| 包名 Package | 显示 `org.caojun.mixedtransit` |
| 签名 SHA1 | 与上面那串一致 |

然后点 **「用 Web Key 请求一次逆地理编码」**（打的是上海人民广场）：

- 返回 `HTTP 200 · status=1 · 上海市黄浦区人民广场…` → **Web Key 正确**
- 返回 `status=0 · info=INVALID_USER_KEY` → Key 填错或没选「Web服务」类型
- 返回 `status=0 · info=USERKEY_PLAT_NOMATCH` → 服务平台类型选错了
- 返回 `status=0 · info=DAILY_QUERY_OVER_LIMIT` → 当日配额用尽
- 返回 `status=0 · info=USERKEY_PLAT_NOMATCH` 或 `INVALID_USER_SCODE` → 见下方排错表

再点 **「申请定位与通知权限」**、同意隐私弹窗后，页面下方会显示地图：

- **地图能渲染出上海人民广场** → **Android Key 正确**（Key 错时地图白屏）
- 定位蓝点出现 → 定位权限与 SDK 正常

## 常见错误码

| info / 现象 | 原因 | 处理 |
|---|---|---|
| `INVALID_USER_KEY` | Key 不存在或抄错 | 对照控制台重新复制 |
| `USERKEY_PLAT_NOMATCH` | 用 Android Key 打 Web 接口（或反过来） | 换成对应类型的 Key |
| `INVALID_USER_SCODE` | SHA1 / 包名与申请时不一致 | 确认填的是 `shared.p12` 的 SHA1、包名是 `org.caojun.mixedtransit` |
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
implementation("com.amap.api:3dmap-location-search:11.3.100_loc11.3.101_sea9.8.1")
```

该合并包**同时包含 3D 地图 + 定位 + 搜索**，自带 so，不需要手动下载 jar/aar 拷进 `libs/`。
不要与 `com.amap.api:navi`（导航 SDK）同时引入——本项目第一版用自研轻量导航，不引导航 SDK。

---

# 四、构建与运行

```powershell
cd MixedTransit
.\gradlew.bat :app:assembleDebug     # 构建
.\gradlew.bat :app:testDebugUnitTest # 单元测试
```

或用工作区脚本：`..\install.bat MixedTransit`

> APK 只带 `arm64-v8a`，x86 模拟器无法运行。

---

# 五、合规与限制（重要）

1. **只用开放平台 API**，不抓包、不逆向高德地图 App 的私有接口。
2. **Web Key 放在客户端理论上可被反编译提取**。个人自用可接受；
   若要分发 APK 或开源，改成自建轻量代理（签名 + 限流 + 缓存）再暴露接口。
3. **隐私合规是硬要求**：`MapsInitializer.updatePrivacyShow/Agree`、
   `ServiceSettings.updatePrivacyShow/Agree` 必须在构造 `MapView` / `PoiSearch` 之前调用，
   否则地图白屏。本工程已在 `MainActivity` 里用首次启动弹窗处理。
4. **共享单车没有开放实时数据**：只能规划骑行路线，不能保证地铁站有车，
   产品文案不得承诺「有车可骑」。
5. **公交/地铁段没有官方导航 SDK**：只能做乘车引导 + 到站提醒；
   地铁内 GPS 不可用，到站提醒以「手动确认」为主，定位只是辅助。
6. **公交数据可能临时改线**：算路时传 `date` / `time`，界面提示「以现场为准」。
7. **商用/上架**需另行确认高德商用授权、地图审图号与测绘合规；本项目定位是个人自用。

---

# 六、后续开发计划

按依赖顺序推进，每步都能独立验证：

1. **Web API 客户端**（`data/`）
   - Retrofit/OkHttp 或手写 HttpURLConnection 均可，先用现有 `checkWebKey` 的写法跑通
   - 用真实响应存 JSON fixture（`app/src/test/resources/`），写解析单测
   - 公交 `segments` 结构嵌套深（`walking` / `bus` / `railway` / `taxi`），务必对着真实数据写
   - 关键字段：`transits[].duration`（含等车）、`cost.transit_fee`、`segments[].walking.steps[].polyline`
2. **混合方案生成**（`domain/`）
   - `MixedRoutePlanner`：拆首末步行 → 骑行替换 → 生成 4 变体
   - 替换阈值：步行 > 500~800m 且 `骑行时长 + 3min 取还车缓冲 < 步行时长` 且骑行 < 5km
   - 骑行终点优先用**地铁站出入口 POI（typecode 150501）**，不用站中心
   - `Scorer`：`等效时间 = 总时长 + 步行分钟×1.5 + 换乘×4min + 票价×0.3min/元 + 2min 接驳风险`
   - 去重键：地铁线路组合 + 上下车站 + 首末接驳方式
3. **UI**（`ui/`）
   - 起终点选择（当前位置 / 地图选点 / 关键字搜索，复用 Inputtips）
   - 方案列表卡片：彩色分段条（`LegColors`）、时长、步行骑行距离、票价、换乘数
   - 地图分段着色：步行灰虚线 / 骑行橙 / 公交红 / 地铁蓝
4. **分段导航**（`nav/`）
   - 状态机：`Navigating(leg) → TransitBoarding → OnTransit → Alighting → Navigating(next)`
   - 骑行/步行：点到折线投影算进度与剩余距离，偏航 > 200m 持续 3 次则重算该段
   - 地铁段：乘车卡片 + 地理围栏到站提醒 + 手动「我已上车/我已到站」按钮
   - TTS 用系统 `TextToSpeech`，不引第三方
