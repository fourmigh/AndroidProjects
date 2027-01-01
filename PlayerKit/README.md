# PlayerKit

独立的 Compose 播放器工程，一个模块 `:player`，同时包含播放能力与观看历史。

## 模块

| 模块 | 说明 |
|---|---|
| `player/`（`:player`） | Media3 播放页、播放器设置、观看历史、视频缓存与下载 |

依赖同级的 `../ComposeWidgets/`：

- `:widgets-theme`：控件配色；
- `:widgets-segmented-widgettheme`：状态标签等 `SegmentedControl`（旧设置界面的依赖保留）；
- `:widgets-multi-progress`：观看历史的双进度条。

## 包结构

```
org.caojun.player
├── Media3PlayerActivity.kt     # ExoPlayer 播放页（进度、倍速、全屏、缓存）
├── PlayerLauncher.kt           # 打开内置 Media3 播放器
├── PlayerPreferences.kt        # 主题色、WiFi/移动网络自动下载等设置
├── DefaultPlayerSetting.kt     # 内置播放器设置与独立下载设置卡片 UI
├── PlayerAccentSetting.kt      # 主题颜色设置 UI
├── PlaybackMethodDialog.kt     # 长按历史操作弹窗（继续播放/复制链接）
├── PlayerConfirmDialog.kt      # 应用内统一确认弹窗
├── PlayerProgressBus.kt        # 播放进度回传宿主
├── PlayerVideoCache.kt         # 播放/下载共用缓存（不自动淘汰）
├── PlayerDownloads.kt          # 下载任务、暂停/继续、列表、ID 查询
├── PlayerDownloadService.kt    # 前台下载服务 + 通知
├── DownloadPanel.kt            # 下载列表 UI（可复用）
└── history/
    ├── HistoryEntry.kt         # 历史条目、每集进度、可用线路
    ├── HistoryStore.kt         # SharedPreferences 读写、预填集、进度合并
    └── HistoryPanel.kt         # 历史列表 UI、展开集、下载状态、双进度条
```

## 观看历史

`HistoryPanel` 只负责显示，数据与动作由宿主提供：

```kotlin
HistoryPanel(
    entries = controller.history,
    onOpen = { entry -> /* 用 Media3 续播 */ },
    onLongPress = { entry -> /* 弹继续播放/复制链接弹窗 */ },
    onDownload = { entry -> /* 下载最近一集 */ },
    onOpenEpisode = { entry, episodeKey -> /* 打开指定集 */ },
    onDownloadEpisode = { entry, episode -> /* 下载指定集 */ },
    onPauseDownload = { _, episode -> /* 暂停下载 */ },
    onResumeDownload = { _, episode -> /* 继续下载 */ },
    onRemoveDownload = { _, episode -> /* 删除下载 */ },
    onRemove = { entry -> /* 删除本地视频并隐藏整部剧 */ },
    onClear = { /* 清空本地视频并隐藏全部历史 */ },
)
```

- 每部剧一条记录，按集名数字顺序显示所有集；宽度足够时 HistoryPanel 为左右两栏：左侧历史记录列表，首次点击选中后右侧显示该剧集数（宽度足够时两列），再次点击已选中的记录直接续播，窄屏回退为单栏展开；
  系列电影也存成一条记录，`episodes` 的 key 是每部电影的 `videoId`，
  按 `EpisodeProgress.order`（上映顺序）显示；
- `HistoryStore.fillVideoUrl()` 只补空视频地址，用于系列预取，不覆盖正在看的线路；
- `EpisodeProgress.sourceInvalid` 标记站点源失效，历史里显示「源失效」；
  `qualityRank` 记录站点画质排序，4K 最高；
- `HistoryStore.replaceEpisodeSource()` 可以在保留观看进度的前提下把一部电影换成新的站点源；
- `PlayerRepairBus` 让宿主在源失效/下载失败时重新搜索并替换，PlayerKit 不直接依赖站点；
- 当前集有时钟标记；
- 同一进度条上用浅色显示下载进度、实色显示观看进度；
- 每集的下载图标随状态变化：下载 / 暂停 / 继续 / 重试 / 删除；
- 删除、清空、删除下载都使用 `PlayerConfirmDialog` 二次确认。
- 删除整部剧/清空历史只在本机隐藏记录（`hide()` / `hideAll()`），保留全部观看进度供详情页继续展示；`visibleEntries()` 给历史列表，`load()` 仍返回全部条目；本地隐藏集合存在单独的 `hidden` key，不参与同步，也不增加 `changeVersion`；重新播放同一部剧时 `unhide()`。

### 跨端历史合并（同步用）

- `HistoryStore.snapshot()` 返回 `HistorySnapshot(entries, deleted, clearedAt)`；`encodeSnapshot()` / `decodeSnapshot()` 负责同步 JSON（格式与 macOS 版一致，`deleted` 的 key 是条目 key 或 `条目key|集key`，值为删除时间）。
- `HistoryStore.mergeRemote(remote)` 用 `HistoryMerge.merge` 合并并写回本地，返回合并结果；与合并先后顺序无关、重复合并结果不变。
- 合并规则：集取并集；每集进度只认真正看过的记录（`p > 0` 或 `d > 0`），`t` 新者胜，集名/URL/m3u8 空值互补，`sources` 按 `sid` 并集；条目当前集、标题、播放器跟随 `at` 较新一端；已有 `series:{id}` 时另一端残留的 `p:{videoId}` 并进对应集后丢弃；按最近活动倒序取前 100 条。
- 删除一集、硬删除（`remove(key)`）、换源替换旧集 key 都会写时间戳墓碑：比标记旧的内容不会从另一端复活，之后重新观看产生更新的时间会自动恢复；`clear()` 记 `clearedAt`。界面上的删除/清空改用本地隐藏，不会影响另一端历史。
- `seedEpisodes()` 对没看过的预填集 `updatedAt` 写 0，不再用当前时间，避免预填动作盖掉另一端的真实进度。
- 所有公开方法已加锁，可从同步线程调用；`HistoryStore.changeVersion` 每次本地同步数据变化（保存、删除、清空、合并）自增，宿主可用它判断是否需要推送；本地隐藏不改变同步数据版本。
- 单测：`./gradlew :player:testDebugUnitTest`（合并、墓碑、系列吸收、100 条截断、交换律/幂等、JSON 往返、`0` 选集归一）。

### 最后画面（搜索页背景与续播）

- `PlayerLastFrameStore(context)` 在退出 Media3 播放器时保存当前帧截图与 `LastPlaybackSnapshot`（历史 key、集 key、标题、集名、进度、时长、平均亮度、截图时间、图片宽高），文件位于 `filesDir/last-frame/last-frame.jpg` 与 `last-frame.json`。
- `Media3PlayerActivity` 的 `PlayerView` 使用 `TextureView`，在 `onPause`（非配置变化）里同步取帧，把 `PlayerView.subtitleView` 字幕覆盖层合成到截图上，再用 `player.videoSize` 裁掉播放器黑边；`PlayerLastFrameStore.publish()` 会立即更新进程内缓存并通过 `onChanged` 通知宿主，磁盘写入在后台线程。
- `loadSnapshot()` / `loadBitmap()` 优先读内存缓存，进程重启后从磁盘恢复；`clear()` 同时清理内存与文件。
- `LastPlaybackSnapshot` 提供 `encodeSnapshot()` / `decodeSnapshot()` JSON 往返；单测：`./gradlew :player:testDebugUnitTest`。

## 视频缓存与下载

- `PlayerVideoCache`：`SimpleCache` + `NoOpCacheEvictor`，目录 `filesDir/media3`；
  不再自动淘汰，也不会因为 APK 更新或系统存储紧张被清空，需要时由设置页手动清空；
- 打开视频时 `BrowserController.ensureDownload()` 会创建当前集下载任务，
  `PlayerDownloads.focus()` 暂停其他任务并把当前集提到最前；
  当前集完成后自动恢复被插队暂停的任务；
- 已下载/下载中的集由 `LocalCacheDataSource` 只读本地缓存：
  缓存未命中时按下载状态等待或提示，不会回退到网络；
- 移动网络默认只允许 WiFi 下载（`PlayerPreferences.downloadOnMobileData = false`），
  播放等待页可临时选择「仅本次使用移动网络下载」；
- 失败任务不会无限等待，播放器显示原因和「重新下载」；
- `PlayerDownloads`：Media3 `DownloadManager` 封装，提供入队、暂停、继续、删除、ID 查询；
- `PlayerDownloadService`：前台下载服务，带通知渠道；
- `Media3PlayerActivity` 使用 `CacheDataSource`，已下载内容优先本地播放；
- `PlayerPreferences.autoDownloadOnWifi` 控制 WiFi 下自动下载：点击播放、回到前台、
  Media3 切集时都会检查；普通剧集下载当前集和下一集，系列电影按上映顺序下载当前部和下一部。

进度通过 `PlayerProgressBus` 从播放器回传；`PlayerLauncher` 负责按
旧历史的 `lastPlayer` 字段保留用于同步兼容，实际统一用 Media3 打开。

在设置页「播放器」卡片中点击「控制栏与手势设置」可进入「Media3 设置」，单独开关控制栏按钮
（播放/暂停、快退/快进、上一集/下一集、时间、进度条、字幕、循环、随机、设置菜单、
全屏、最小全屏、VR、缓冲圈），设置保存在 `PlayerPreferences`，下次打开播放器生效。

「Media3 设置」底部可进入「手势与播放」：左侧上下滑调亮度、右侧上下滑调系统音量、
横向滑快进/快退、长按临时倍速；可设置滑动范围、长按倍速值和手势提示。
亮度只作用于当前播放窗口，退出播放器恢复系统亮度。

`PlayerLauncher.launchMedia3` 支持传 `episodes: List<PlayerEpisode>` 作为播放列表；
`PlayerEpisode.historyKey` 用于跨历史条目切集。系列电影现在存成同一条历史，
播放列表里的每一部共用这条历史的 key，切集时只更新 `episodeKey`。

`titleAlpha` 参数控制播放器标题栏背景不透明度，宿主可传入自己的浮层透明度，
让播放器标题栏和底部导航栏共用一个设置值；播放器通过 `PlayerOverlaySettings`
实时观察，播放中调整也会立即生效。

播放页固定横屏（`sensorLandscape`），进入时自动隐藏系统状态栏和导航栏；全屏按钮只切换系统栏显示/隐藏，不再切换方向。播放期间设置 `FLAG_KEEP_SCREEN_ON` 阻止屏幕空闲休眠和调暗，暂停/播完/退出时清除。
横屏时标题栏与 Media3 进度条同步：进度条停到底部时标题栏保持，
进度条真正移出屏幕时标题栏向上滑出，显示时从上方滑入；
点击屏幕显示标题栏、中央按钮和底部控制栏，播放中自动隐藏后
标题栏和进度条停在 Media3 第一段位置；双击屏幕继续隐藏进度条和标题栏，
单击屏幕重新呼出控制栏；
浮层透明度范围 0～1，0 为完全透明。

Media3 切集时通过 `PlayerProgressListener.onEpisodeChanged(key, episodeKey, episodeName)`
通知宿主，宿主可据此更新「当前集」并触发下一集自动下载。

## 构建

```powershell
cd PlayerKit
.\gradlew.bat :player:assembleDebug
```

WebFilm 通过 `projectDir` 引用：

```kotlin
include(":player")
project(":player").projectDir = file("../PlayerKit/player")
```
