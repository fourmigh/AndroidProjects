# 影视浏览器（WebFilm）

一个只用来浏览 **茶杯狐（1cbh.cc）** 的 Android 网页壳：原生底部导航（栏目从网页读取）+ WebView，
隐藏原站顶部导航、公告、广告、页脚和下载推广，只保留影片列表与播放器。

> 仅建议自用安装，不建议上架应用商店。App 只做网页封装和本地临时缓存/下载，
> 视频内容由站点提供，版权归其合法持有人所有。

## 功能

- **底部栏目动态读取**：从原站导航解析「首页 / 电影 / 电视剧 / 综艺 / 动漫 / 短剧…」，
  按栏目名自动匹配图标
- **可配置底部栏**：在「我的 → 栏目」勾选要显示的栏目、拖动右侧手柄调整顺序、调整浮层透明度；
  透明度范围 0%～100%，同时作用于底部导航栏和播放器标题栏，播放中调整也会立即生效；
  显示数量按屏幕宽度自动计算（每个栏目至少 50dp）；默认一个都不勾选，
  一个栏目都没选时主界面显示搜索页
- **搜索首页**：没有勾选栏目时，主界面显示居中的搜索框，底部只有「搜索 / 我的」；
  搜索后加载站点搜索结果页，返回可回到搜索首页。退出 Media3 播放器时会保存最后画面，
  搜索页用截图作背景（按亮度加遮罩、搜索卡片半透明）；横屏截图配竖屏搜索页时改用整图的
  模糊氛围底并在卡片上方显示完整 16:9 小预览；底部提示「点击空白处继续播放」，
  点击空白从上次进度续播，输入框聚焦时先收键盘不误触，删除/清空历史自动清理背景
- **精简页面**：隐藏原站 header、公告条、页脚、广告位、下载 App 推广
- **半透明底部栏**：页面延伸到导航栏后面，底部自动留出等高空间，滚到底时内容不被遮挡、可点击
- **广告拦截**：隐藏广告位、拦截 `ads.min.css` 广告样式（不拦 `/iyads/js` 等播放器依赖脚本）
- **全屏横屏**：站内播放器全屏时自动转横屏，退出恢复竖屏；
  播放页横屏自动隐藏系统状态栏和导航栏，标题栏与进度条同步显示/隐藏；
  进度条停到底部时标题栏保持，进度条真正移出时标题栏向上滑出，显示时从上方滑入；
  竖屏点击屏幕显示标题栏、中央按钮和底部控制栏，播放中自动隐藏后标题栏和进度条停在底部；
  双击屏幕继续隐藏进度条和标题栏，单击屏幕重新呼出控制栏；边缘上滑可临时呼出系统栏
- **观看历史**：每部剧一条记录，展开后按集号显示所有集；当前集有时钟标记；
  记录会记住上次使用的播放器，点击直接续播，长按可切换播放器；
  第一次打开播放页时自动预填当前线路的所有集，之后可以直接从历史打开或下载
- **局域网历史同步（合集）**：同一 Wi-Fi 下与 Mac 版 WebFilm 同步观看历史，两端历史合并成同一份清单——
  同一部剧/系列只留一条，集数和进度取并集，每集取最新进度，当前集跟随最近观看的一端；
  首次配对自动发现 Mac，两端显示同一组 6 位数字（SAS），比对一致后点「允许」即可，不需要输码或扫码；
  之后回前台、切后台和播放中每 60 秒（仅 Wi-Fi）自动同步，删除/清空/换源也会在两端保持一致；
  自动发现不到时可在设置里手动填 Mac 的 `IP:端口` 配对
- **系列电影自动整合**：看了一部系列电影后，后台用 TMDb 查出整个系列，
  再去站点搜索每部电影的地址，像电视剧一样合并成一条历史，展开就是各部电影；
  同时后台抓取每部电影的播放页、解析出 m3u8 预填进历史，未看过的电影也能直接播放和下载
- **打开即下载 / 只播本地**：打开某一集后自动创建下载任务，播放器只读本地缓存；
  本地还没有数据时显示「下载中」，下载器写入一部分就继续播一部分；
  已下载的集不会偷偷回退到网络
- **下载优先级**：当前播放的集自动插队，其他下载暂时暂停；
  当前集完成后恢复原来的下载队列
- **移动网络下载**：设置里新增开关，默认关闭；关闭时只允许 WiFi 下载，
  播放等待页可临时选择「仅本次使用移动网络下载」
- **下载状态提示**：暂停时询问是否继续，失败时显示原因并支持重新下载
- **视频下载**：使用 Media3 `DownloadManager`；每集可下载、暂停、继续、删除；
  同一条进度条上用浅色显示下载进度、实色显示观看进度
- **WiFi 自动下载**：默认开启；点击播放、回到前台、Media3 切集时都会检查一次，
  下载历史里每部剧的当前集和下一集；系列电影按上映顺序只下载当前部和下一部
- **主题颜色**：设置里可选强调色，App 主色和播放器进度条、控制按钮同步
- **缓存管理**：设置里显示网页缓存、视频缓存占用，清除前二次确认
- **网页播放器禁用**：默认播放器不是「App 内」时，隐藏网页播放器，避免返回后自动播放
- **流量统计**：在「我的 → 流量」查看今日 / 本周 / 本月 WiFi 与移动数据用量；
  系统提供本 App 的每日 bucket 时额外显示月历，否则只显示汇总；当前网络显示 WiFi / 4G / 5G
  （需要系统「使用情况访问」和电话权限，4G/5G 历史用量仍合并统计）
- **站外拦截**：非当前站点的主框架跳转、弹窗、APK 下载全部拦截
- **外部播放器 / 投屏**：从播放页解析真实 m3u8，可交给 MX Player、VLC 等外部应用
- **播放方式菜单**：点线路里的某一集，可选「App 内播放（WebView）/ Media3 / 外部播放器 / 复制链接」
- **Media3 播放器**：内置 ExoPlayer，支持进度条、倍速、全屏，使用 Media3 自带控制栏
- **默认播放器接管**：默认播放器默认是 Media3；网页里点线路、集数、立即播放会直接交给对应播放器；
  选「App 内」时仍用网页播放器
- **可改域名**：站点换域名时在「我的 → 设置」里修改，无需重新打包

## 工程结构

```
WebFilm/
├── app/        # 主 App：WebView、搜索首页、底部栏目、历史、设置、历史同步业务（sync/）
├── traffic/    # 可复用流量统计模块：查询、月历 UI、权限、文案
└── gradle/     # 版本目录
```

播放器来自同级的独立工程 `../PlayerKit/player`，通过 `projectDir` 引用：

```
PlayerKit/
└── player/     # Media3、默认播放器、播放方式菜单、观看历史、视频缓存与下载
```

局域网通讯通道来自同级的独立工程 `../LanLink/link`（`org.caojun.lanlink`，与 macOS 版
[`MacProjects/LanLink`](../../MacProjects/LanLink/README.md) 线协议一致）：只负责发现、数字比对配对、
加密通道和路由收发；WebFilm 在 `sync/HistorySyncManager` 里注册/调用 `history/sync` 路由，业务负载是
PlayerKit 的历史快照。首次配对时会自动发现同一 Wi-Fi 下的 Mac 并显示 6 位数字让两端比对。

系列电影数据来自同级的独立工程 `../MovieDb/series`：

```
MovieDb/
└── series/     # TMDb 系列查询、标题清洗、本地缓存
```

TMDb 的 API Key 通过环境变量 `TMDB_API_KEY` 提供，不写进代码，也不放 `local.properties`：

1. 打开 <https://www.themoviedb.org/settings/api>（登录 TMDb 账号，进入 API 设置页）；
2. 复制 **「API 密钥（API Key）」** 这一项（v3 auth，32 位十六进制）；
   **不要**使用 **「API 读访问令牌（API Read Access Token）」**，那是 v4 Bearer Token，
   本项目请求方式是 `?api_key=...`；
3. 设置用户环境变量（只对之后新启动的进程生效）：
   ```powershell
   setx TMDB_API_KEY "你的API密钥"
   ```
4. 重启 Android Studio / 终端后构建，Gradle 读取该环境变量并注入 `BuildConfig.TMDB_API_KEY`。

控件来自同级的独立工程 `../ComposeWidgets/`，通过 `projectDir` 引用：

- `widgets-theme`：集中维护控件配色，`WidgetTheme` / `LocalWidgetColors`；
- `widgets-segmented-widgettheme`：N 选一控件 `SegmentedControl`；
- `widgets-bottom-nav`：图标 + 文字的底部导航 `BottomNavBar`；
- `widgets-multi-progress`：多段进度条 `MultiProgressBar`。

`traffic/` 对外提供两层：

- `TrafficStore`：流量查询、权限检查、网络监听、格式化（无 UI）；
- `TrafficPanel()`：默认界面（汇总、月历、单日详情、授权引导），用宿主的 `MaterialTheme`。

`player/` 对外提供：

- `Media3PlayerActivity` / `PlayerLauncher`：内置 ExoPlayer 播放，使用 Media3 控制栏；
- `PlayerPreferences` + `DefaultPlayerSetting()`：默认播放器、WiFi 自动下载设置；
  选中 Media3 后长按 Media3 选项打开「Media3 设置」，单独开关控制栏按钮；
  设置页底部「手势与播放」可开关亮度、音量、滑动快进、长按倍速；
- `PlayerAccentSetting()`：主题颜色设置；
- `PlaybackMethodDialog()`：播放方式菜单；
- `PlayerProgressBus`：把播放进度回传给宿主的观看历史；
- `PlayerVideoCache` / `PlayerDownloads` / `PlayerDownloadService`：视频缓存与离线下载；
- `history/`：`HistoryEntry` / `HistoryStore` / `HistoryPanel`，历史存储、每集进度、展开列表和下载状态。

模块的 `AndroidManifest.xml` 声明了 `ACCESS_NETWORK_STATE`、`READ_PHONE_STATE`、
`PACKAGE_USAGE_STATS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC`、`POST_NOTIFICATIONS`，
构建时自动合并到主 App；主 App 只保留 `INTERNET`。
播放器模块的网络播放共用 `INTERNET`，外部播放器走 Intent；下载使用前台服务，
Android 13+ 首次下载时请求通知权限。界面文案都在各模块的 `res/values/strings.xml`。

## 构建与安装

```powershell
# 在 OpenCode 的项目会话里
/install                         # debug
/install release                 # release
```

或单独构建：

```powershell
cd WebFilm
.\gradlew.bat assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

- minSdk 26，targetSdk 36
- 复用仓库共享签名 `keystore/shared.p12`
- 包名 `org.caojun.webfilm`

## 站点适配说明

站点是 Maccms 风格的定制模板，页面结构改版时主要改这几个地方：

### 1. 页面精简：`web/PageInjector.kt`

- `CSS_RULES`：隐藏原站顶部导航 `.myci-header__top`、页脚、`iyads` 广告、PC 侧栏
- `INJECT_JS`：按文本隐藏「公告通知」「下载 App」等推广，并把 `target="_blank"`
  改成当前页打开（否则点击影片没反应）
- 选择器失效时，用 Chrome 打开 `chrome://inspect` 调试 WebView，找到新的 class 后替换

### 2. 底部栏目：`PageInjector.EXTRACT_NAV_JS`

- 扫描 `.myci-header__menu a`、`.cms-seo006-h5-header a` 等原站导航链接
- 按路径去重，只保留站内链接，回传给 `BrowserController.onNav`
- 栏目名按关键词映射图标（首页 / 电影 / 电视剧 / 综艺 / 动漫 / 短剧 / 资讯 / 专题）
- 结果缓存在 `SharedPreferences`，启动时先用缓存、首页加载后再刷新
- 站点改导航结构时，调整这段选择器即可

### 3. 视频地址解析：`PageInjector.EXTRACT_LINES_JS`

播放页把线路放在全局变量 `temLineList` 中，`file` 字段格式为：

```
3 位随机前缀 + Base64(URL 编码后的地址)
58jaHR0cHM6...  ->  aHR0cHM6...  ->  https%3A%2F%2F...  ->  https://...
```

脚本也支持从 `temPlayRenderCode` 的 iframe `url=` 参数兜底。
站点若更换播放器模板，需要同步调整这段解析逻辑。

### 4. 网页播放器禁用：`PageInjector.DISABLE_WEB_PLAYER_JS`

默认播放器不是「App 内」时，在页面开始可见 / 加载完成时注入：

- 移除或停用播放器 iframe（`dxfbk`、`player` 等）；
- 隐藏 `.myci-player`、`.aliplayer-box`、`#custom_player_box`；
- 重写 `HTMLMediaElement.prototype.play`，阻止页面自动播放；
- 用 `MutationObserver` 清理后插入的播放器元素；
- 保留 `temLineList` 和集数列表，不影响线路解析。

站点改播放器结构时，调整这里的 iframe 和容器选择器。

### 5. 系列电影整合：`BrowserController` + `MovieDb` + `SiteMovieSearcher`

电影播放入口（默认选集 `0`）会触发一次后台识别：

1. `SeriesResolver` 用标题查 TMDb，拿到 `belongs_to_collection` 和合集下所有电影；
2. `SiteMovieSearcher` 请求站点的 `/public/auto/search1.html?keyword=片名`，
   解析 `/v/{videoId}/{sid}` 的所有候选，过滤「解说 / 预告 / 花絮」，
   按画质排序：`4K > 1080P/蓝光 > HD > 720P > 标清 > 未知`；
3. 整个系列写成**一条**历史，结构和电视剧一致：每部电影是 `episodes` 里的一集，
   key 用 `videoId`，`order` 记录上映顺序；
4. `PlayPageResolver` 逐个请求 `/p/{videoId}/{sid}/0`，从页面源码的 `temLineList`
   解出 m3u8，再用 `Range: bytes=0-31` 验证状态 200/206 且内容以 `#EXTM3U` 开头；
   画质最高的候选不可用时自动换下一个；
5. 历史展开后每部电影是一集，复用电视剧的展开、进度、下载、删除 UI。

- 识别结果缓存在 `SharedPreferences`（按清洗后的标题）；
- 每部电影只写入一个最终选中的 `videoId`，不会把同一部电影的不同画质都塞进历史；
- 全部候选都不可用时保留画质最高的候选，并标记「源失效」；
- 下载失败或播放发现源失效时，`PlayerRepairBus` 会让宿主自动重新搜索、验证、
  替换历史源并重新播放；

站点改搜索接口时，只需要改 `SiteMovieSearcher`。

## 已知限制

- **外部播放器可能 403**：部分 CDN 校验 `Referer`，外部播放器不带站点 Referer 时无法播放；
  此时请继续用站内播放，或复制链接到支持自定义请求头的播放器。
- **投屏依赖外部应用**：App 自身不实现 DLNA，通过系统选择支持投屏的播放器完成。
- **iframe 内广告无法完全隐藏**：跨域 iframe 不受页面 CSS 影响，只能靠禁止新窗口。
  另外不能拦截 `/iyads/js` 下的脚本——播放器模板依赖其中的通用库，拦了会黑屏。
- **跨域 iframe 线路无法记录进度**：部分线路把 DPlayer 放在 `dxfbk.com` 的 iframe 里，
  主文档读不到 `<video>`，这类线路只记录集数；主文档播放的线路和 Media3 播放可以记录进度和续播。
- **域名可改但路径规则固定**：分类路径来自网页导航，换到不同模板的站点时会重新读取；
  但读取失败时只保留「首页」，不再展示可能过期的内置分类。
- **底部栏显示数量随屏幕变化**：勾选超过当前屏幕能放下的数量时，底部只显示排序靠前的部分，
  「栏目」页会显示当前上限。
- **流量统计的 4G/5G 合并**：Android 系统只按 WiFi / 移动数据统计，无法拆分 4G 和 5G 的历史用量；
  当前网络制式通过 `READ_PHONE_STATE` 读取，双卡、VPN、部分厂商 ROM 的统计可能偏差，页面标注「仅供参考」。
- **没有每日数据时只显示汇总**：部分 ROM 只保留当天或按大桶聚合，App 会隐藏月历，
  只显示今日 / 本周 / 本月，避免展示错误的每日数据。
- **视频缓存目录已迁移**：下载和播放缓存从 `cacheDir/media3` 改到 `filesDir/media3`，
  不再被系统自动清理；旧目录里的下载内容新版本读不到，会通过
  `PlayerDownloads.reconcile()` 标记失效，需要重新下载一次。
- **旧版本下载需要重下**：旧任务的内容在旧缓存目录或已被系统清理时，删除该集下载后重新下载即可。
- **首次打开需要等待**：现在播放只读本地缓存，第一次打开某一集需要先下载到第一个分片才能开始播放；
  下载速度取决于源站和当前网络。
- **移动网络默认不下载**：移动网络下打开未下载的集，会提示「仅本次使用移动网络下载」；
  如果一直不下载，播放会停留在等待页。
- **下载缓存不会自动清理**：`filesDir/media3` 会持续占用空间，需要定期在设置里手动清理。
- **自动下载任务可能较多**：WiFi 自动下载会覆盖所有历史剧的当前集和下一集，历史多时会占用较多空间。
- **系列电影依赖 TMDb**：需要能访问 `api.tmdb.org`；查不到合集的电影按普通电影显示。
- **系列匹配可能不准**：站点标题与 TMDb 片名不一致时可能匹配失败或匹配到同名影片，
  失败的电影不会进入系列，仍按普通历史显示。
- **m3u8 预取可能失败**：个别线路的播放页结构或防盗链不同，解析不到时保留播放页地址，
  点开后再由 WebView/播放器接管；失效线路仍可能需要手动换线路。
- **站点改版会失效**：所有适配都集中在 `PageInjector.kt`，便于快速修复。
- **局域网同步要求同一 Wi-Fi 且两端 App 都打开**：Mac 是同步中心（服务端），Android 回到前台、切后台、播放中每 60 秒（仅 Wi-Fi）或手动点「立即同步」时发起同步；Mac 合盖/退出、手机没打开时不会同步，下次连上自动补齐。路由器开了 AP 隔离或屏蔽组播时自动发现不到，改用手动填 `IP:端口`。
- **同步只合并历史**：视频文件、下载缓存、网页缓存、设置和栏目都各管各的；合并后的当前集/下一集可能触发 Wi-Fi 自动下载，失效的 m3u8 走现有自动重搜换源。删除和清空用时间戳墓碑同步，依赖两端系统时间自动对时；两端都需要升级到带同步的版本，旧版本保存时会丢掉墓碑。
- **Mac 首次开启同步**需要在「本地网络」权限弹窗里点允许，应用防火墙可能询问是否允许传入连接。

## 技术要点

- 单 Activity + Compose + 常驻 WebView
- 开放 JS / DOM Storage / 第三方 Cookie / 混合内容，保证第三方解析播放器能工作
- `onShowCustomView` 实现播放器全屏与横屏
- `JavascriptInterface` 回传页面标题、m3u8 线路和网页导航
- 底部栏目顺序、勾选、透明度存 `SharedPreferences`，数量按屏幕宽度计算
- 栏目排序用 `sh.calvin.reorderable` 的拖拽手柄，松手后保存
- 启动与返回目标取排序后的第一个勾选栏目，不特殊对待「首页」
- 可选播放器用 Media3 / ExoPlayer（`media3-exoplayer` + HLS + UI），请求头带 Referer 和移动端 UA
- 观看进度：WebView 播放时读取主文档 `<video>`，Media3 播放时读取 `ExoPlayer.currentPosition`，
  都写入同一份历史；同一集不同线路共用进度
- 每条历史记录 `lastPlayer`（web / media3 / external）和当前线路 m3u8：
  点击历史直接用上次的播放器；长按历史弹出播放方式菜单
- 电影识别到系列后，整个系列存成一条历史，`episodes` 的 key 是每部电影的 `videoId`，
  `EpisodeProgress.order` 决定「第几部」的顺序，和电视剧完全同构；
  Media3 播放列表共用同一条历史的 key，切到下一部时只更新当前 `episodeKey` 和进度
- 播放器模块 `:player` 自带 Media3 依赖，主 App 只依赖模块；播放进度通过 `PlayerProgressBus` 回传
- 控件配色集中在 `ComposeWidgets/theme` 的 `WidgetTheme`，默认跟随宿主 `MaterialTheme`；
  `ComposeWidgets/segmented/widgettheme` 的 `SegmentedControl` 用于「我的」顶部页签和默认播放器，
  `ComposeWidgets/bottom-nav` 的 `BottomNavBar` 用于底部导航
- 页面延伸到底部栏后面，通过注入 `body { padding-bottom }` 让内容能滚到导航栏上方
- 流量按天查询、按 UID 统计，整月结果缓存，避免部分 ROM 的跨天 bucket 把整月流量堆到 1 号
- 先用 `queryDetailsForUid` 探测本 App 最近 14 天是否有跨天 bucket：
  有则显示月历，没有则只显示今日 / 本周 / 本月汇总
- 当前网络类型用 `ConnectivityManager` + `TelephonyManager.dataNetworkType` 判断，需要 `READ_PHONE_STATE`
- 历史记录用 `SharedPreferences` + JSON，最多 100 条；删除标记和清空时间存在同一 `SharedPreferences` 的 `deleted` / `cleared_at` key，`entries` 的 JSON 结构不变
- 历史同步：`HistoryStore.snapshot()/mergeRemote()` 走 `HistoryMerge`（集合合并、新进度胜出、系列合集吸收、墓碑、前 100 条）；`LanLink` 用 ECDH P-256 + SAS 数字比对配对，握手后 AES-256-GCM 加密，已配对公钥固定；`history/sync` 路由只搬快照 JSON 字节
- 最后画面：PlayerKit 的 `PlayerLastFrameStore` 把 `last-frame.jpg/.json` 存在 `filesDir/last-frame/`，Media3 播放页用 `TextureView` 退出时同步取帧并裁掉播放器黑边，先在主线程发布到内存缓存再后台写磁盘；搜索页用软件模糊生成氛围底图，横竖屏方向不一致时避免 `ContentScale.Crop` 只露出中间一小条
