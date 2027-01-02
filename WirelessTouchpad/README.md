# WirelessTouchpad（Android）

手机无线触摸板独立模块：把手机整屏变成触摸板，通过局域网控制 Mac 版 WebFilm 的播放器手势和鼠标。
独立 Gradle 工程，模块 `:touchpad`（`org.caojun.touchpad`）和预览用 `:demo`，
通过 `../LanLink/link` 复用 `:lanlink` 的加密通道与配对信息，不依赖 WebFilm 或 PlayerKit。

## 功能

- **播放器模式**：单指调亮度/音量、快进快退，双击暂停/播放；双指捏合全屏、上下滑关闭/最小化；
- **鼠标模式**：单指移动光标、轻触左键；双指轻触右键、滑动滚动；
- **真实无线传输**：LanLink 持久加密会话，一次握手后连续发送动作帧，断线自动重连；
- **配置协商**：连接时通过 `touchpad/config` 获取 Mac 的快进时长和支持动作列表，旧 Mac 回退默认值；
- **独立界面**：全屏横屏、屏幕常亮、顶部悬浮栏、手势提示，不加载网页、不注入 WebView；
- **WebFilm 集成**：复用「观看历史同步」的已配对 Mac 和地址缓存，从「我的 → 设置」进入。

## 手势映射

### 播放器模式（默认）

| 手机手势 | 动作 | 对应 Mac 行为 |
|---|---|---|
| 单指上下滑（起点在左半区） | `BrightnessDelta` | 调亮度 |
| 单指上下滑（起点在右半区） | `VolumeDelta` | 调音量 |
| 单指左右滑 | `SeekBegin / SeekMove / SeekEnd` | 快进 / 快退，整屏宽约 120 秒，松手提交 |
| 单指双击 | `PlayPause` | 暂停 / 播放 |
| 双指张开 / 捏合 | `FullScreen(enter)` | 进入 / 退出全屏 |
| 双指上滑 | `CloseWindow` | 关闭播放器 |
| 双指下滑 | `MinimizeWindow` | 最小化窗口 |

识别规则：

- 单指移动超过 0.015 后锁定主方向（上下或左右），本次手势中途不切换动作；
  左右半区按手势起点判断。
- 双指同时跟踪间距相对变化与中心纵向位移：哪项先达到阈值就先触发哪项
  （捏合阈值 0.20，纵向阈值 0.18），触发后本次手势不再触发其他动作。
- 双指手势开始后，必须等所有手指抬起才允许下一次单指手势，避免抬手误触亮度/音量。
- 全屏、关闭、最小化都有 0.6 秒防抖；全屏与窗口滑动分别计时，同一手势只触发一次。
- 触摸被取消时，进行中的快进/快退以 `SeekEnd(commit = false)` 结束，不提交进度。
- 快进/快退过程中第二指落下时，立即发送 `SeekEnd(commit = false)` 并转为双指手势。

### 鼠标模式

按 Mac 触控板习惯映射，不做左右半屏点击分区：

| 手机手势 | 动作 | 对应 Mac 行为 |
|---|---|---|
| 单指移动 | `MouseMove` | 相对移动光标 |
| 单指轻触（≤300ms，未移动） | `LeftClick` | 左键单击 |
| 双指轻触（≤300ms，未滚动） | `RightClick` | 右键单击 |
| 双指中心滑动 | `MouseScroll` | 滚动 |

识别规则：

- 单指移动超过 0.006 后开始按增量发送 `MouseMove`，之后不再判定为轻触；
- 双指中心移动超过 0.012 后开始按增量发送 `MouseScroll`，之后不再判定为右键；
- 单指已经移动后再落下第二指，只当作滚动/手势，不触发右键；
- 三指及以上直接锁定，直到全部抬起；
- 触摸被取消时不补发点击。

## 包结构

```
touchpad/src/main/java/org/caojun/touchpad/
├── TouchpadController.kt          # 手势 → 节流合并 → 传输；模式切换、连接状态
├── core/
│   ├── TouchpadAction.kt          # 触摸点、动作模型与模式
│   ├── TouchpadGestureEngine.kt   # 播放器手势状态机，纯 Kotlin
│   └── TouchpadMouseGestureEngine.kt # 鼠标手势状态机，纯 Kotlin
├── protocol/
│   ├── TouchpadCodec.kt           # 业务协议编解码，路由 touchpad/control
│   └── TouchpadConfig.kt          # touchpad/config 配置解析与动作名映射
├── transport/
│   ├── TouchpadTransport.kt       # 传输接口与目标设备
│   ├── FakeTouchpadTransport.kt   # 单测/预览用假传输
│   └── LanLinkTouchpadTransport.kt # LanLink 持久加密会话真实传输
└── ui/
    └── WirelessTouchpadScreen.kt  # 全屏触摸板界面（文案在 res/values/strings.xml）
```

## 界面

`WirelessTouchpadScreen(controller, onClose)` 是全屏深色界面：

- 整屏是手势操作区，播放器模式下显示淡淡的左右半区分隔线；
- 顶部悬浮控制条：退出按钮、目标设备名与连接状态、手势/鼠标模式切换；
  落在顶栏上的触摸会被拦截，不会同时触发下层手势区；
- 屏幕中央短暂显示当前动作提示（快进/快退时间、亮度/音量、点击、滚动等）；
- 返回键/系统返回手势也触发 `onClose`；
- 显示期间保持屏幕常亮并强制横屏（`SCREEN_ORIENTATION_SENSOR_LANDSCAPE`），退出时恢复；
- 未连接时手势不会发送，只在顶部显示连接状态。

这里的「退出」只关闭手机上的触摸板界面；双指上滑的「关闭播放器」才是让 Mac 关闭播放器。

## 连接与传输

`LanLinkTouchpadTransport` 的行为：

- `connect` 在后台线程先请求 `touchpad/config` 协商 Mac 配置，再完成 LanLink 加密握手；
  配置请求失败/旧 Mac 未注册路由时回退默认配置（快进 120 秒、全部动作支持），不影响连接；
- 之后复用同一条连接连续发送 NOTIFY 帧；所有动作编码后按顺序在单个后台线程发送，不阻塞界面线程；
- 对端断开或连接异常时回调 `onDisconnected`，按 `reconnectDelayMs * attempt` 退避重连
  （默认最多 3 次）；重连耗尽后回调 `onError`；
- 主动 `disconnect()` 不触发断开回调，也不会自动重连；
- `shutdown()` 释放后台线程，宿主销毁页面时调用。

手机与 Mac 必须先在 WebFilm 的「观看历史同步」里完成数字比对配对。触摸板与同步共用
`webfilm_lanlink` 偏好文件里的本机身份和已配对设备，因此不需要第二次配对。

## 宿主接入示例

Android WebFilm 里的实际接法（见 `webfilm/touchpad/TouchpadActivity.kt`）：

```kotlin
val lan = LanLink(
    context = applicationContext,
    serviceType = HistorySyncManager.SERVICE_TYPE,
    defaultDeviceName = HistorySyncManager.defaultDeviceName(),
    prefsName = HistorySyncManager.LANLINK_PREFS,
)
val transport = LanLinkTouchpadTransport(lan.client)
val controller = TouchpadController(transport).apply {
    connect(TouchpadTarget(deviceId, deviceName, host, port))
}
WirelessTouchpadScreen(
    controller = controller,
    onClose = { finish() },
)
// 页面销毁时
controller.disconnect()
transport.shutdown()
```

设备地址可以复用 `HistorySyncManager.resolveAddressForTouchpad(device)`：
先试上次记住的地址，连不上再用 Bonjour 发现一次。

## 协议

### 配置协商：`touchpad/config`

连接前通过 LanLink 普通 request 拉取 JSON，例如：

```json
{
  "protocolVersion": 1,
  "seekRangeSeconds": 120,
  "supportedActions": ["brightnessDelta", "volumeDelta", "seekMove", "playPause", "mouseMove", "leftClick"]
}
```

- `protocolVersion` 与当前 `TouchpadCodec.VERSION` 不一致时回退默认配置；
- `seekRangeSeconds` 用于计算快进/快退提示时间，实际跳转由 Mac 按同一配置执行；
- `supportedActions` 是 Mac 支持的动作名，控制器会过滤掉不在列表里的动作；
- 字段缺失、空列表、非法 JSON 或请求失败时回退 `TouchpadConfig.DEFAULT`（120 秒、全部动作）。

### 动作：`touchpad/control`

每个动作编码成一帧大端字节：

```
byte 0: 协议版本（当前 1）
byte 1: 动作类型
之后:   参数（float32 / bool 单字节），无参数动作到此结束
```

| 类型 | 动作 | 参数 |
|---|---|---|
| `0x01` | `BrightnessDelta` | float32 delta |
| `0x02` | `VolumeDelta` | float32 delta |
| `0x03` | `SeekBegin` | 无 |
| `0x04` | `SeekMove` | float32 ratio（-1..1，整屏宽对应配置的 `seekRangeSeconds`） |
| `0x05` | `SeekEnd` | bool commit |
| `0x06` | `PlayPause` | 无 |
| `0x07` | `FullScreen` | bool enter |
| `0x08` | `MinimizeWindow` | 无 |
| `0x09` | `CloseWindow` | 无 |
| `0x0A` | `MouseMove` | float32 dx + float32 dy |
| `0x0B` | `LeftClick` | 无 |
| `0x0C` | `RightClick` | 无 |
| `0x0D` | `MouseScroll` | float32 dx + float32 dy |

鼠标坐标与滚动增量都是相对触摸区域的归一化值，向右/向下为正。Mac 端
[`TouchpadKit`](../../MacProjects/TouchpadKit/README.md) 按主屏尺寸换算成系统光标位移和滚动像素。

控制器对亮度、音量、`SeekMove`、`MouseMove`、`MouseScroll` 按 33ms 节流：
间隔内位移/增量累加、进度只保留最新值，下一帧或抬手时补发；双击、点击、全屏、
关闭、最小化等离散动作立即发送。切换模式会取消进行中的快进/快退并重置两个手势引擎。

## Demo

`:demo` 是独立预览 App，使用 `FakeTouchpadTransport`，只验证界面和手势识别，不联网：

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
sh gradlew :demo:assembleDebug
adb install -r demo/build/outputs/apk/debug/demo-debug.apk
adb shell am start -n org.caojun.touchpad.demo/.MainActivity
```

真实使用请从 Android WebFilm 的「我的 → 设置 → 无线触摸板」选择已配对的 Mac。

## 测试

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
sh gradlew :touchpad:testDebugUnitTest
```

单测覆盖：播放器手势（亮度/音量/快进快退/双击/双指捏合与上下滑/阈值竞争与防抖）、
鼠标手势（移动/左右键/滚动/三指锁定）、非法协议帧、配置解析与动作过滤、节流合并与抬手补发，
以及 `LanLinkTouchpadTransport` 的真实回环（配置协商与回退、配对后连续发送、断线自动重连、主动断开不回调、连接失败）。

## 限制

- 手机与 Mac 必须在同一 Wi-Fi，且 Mac 版 WebFilm 已开启局域网同步；
- Mac 端需要辅助功能权限才能注入鼠标事件，否则只有播放器/窗口动作生效；
  Mac 版 WebFilm 设置里的「无线触摸板」卡片可直接查看授权状态并跳到辅助功能设置；
- 暂不支持多显示器光标换算、键盘输入或文件传输。
