# QuickSettings（快捷设置）

把「设置 → 开发者选项 → 无线调试 → 打开」这条长路径压缩成一个开关，同时提供一个常用设置项的搜索入口。

## 效果

打开 App 后：

- 主卡片直接显示无线调试状态，点开关即可切换（Shizuku 一次性授权后）。
- 显示 mDNS 发现的 `adb connect ip:port`，一键复制；首次配对时显示 `adb pair ip:pairPort`。
- 下方搜索框可过滤 30+ 个常用设置项，点进去直达对应页面；搜不到时一键唤起系统设置搜索。

## 一键开关的原理

无线调试的真实状态是 `Settings.Global` 的 `adb_wifi_enabled` 键，system_server 的
`AdbDebuggingManager` 监听它，写入后会真正起停无线调试（与
`adb shell settings put global adb_wifi_enabled 1` 等价）。

普通应用没有写这个键的权限，所以首次使用需要：

1. 安装 [Shizuku](https://github.com/RikkaApps/Shizuku) 并激活；
2. 在本 App 里点「立即授权」（或在授权引导里允许 Shizuku 权限）；
3. App 通过 Shizuku 的 UserService 执行一次
   `pm grant org.caojun.quicksettings android.permission.WRITE_SECURE_SETTINGS`；
4. 之后 App 自己就有写系统设置的权限，**不再依赖 Shizuku 常驻**，重启手机也有效；卸载重装才需要重新授权。

如果 Shizuku 不可用，开关不会直接失败：可以点「打开系统无线调试页」，
App 会按「无线调试 Activity → fragment 参数 → 开发者选项 → 设置首页」逐级回退。

## 搜索与直达

内置索引覆盖网络、显示、声音、电池、应用、系统、开发者七组，全部使用公开的
`Settings.ACTION_*`。直达失败时自动改为「在系统设置中搜索该项标题」，
依次尝试 `android.settings.APP_SEARCH_SETTINGS`、`com.android.settings.action.SETTINGS_SEARCH`，
最后退到设置首页。国产 ROM 不支持系统搜索时，至少内置项仍然可用。

## 构建与安装

```powershell
cd F:\Github\AndroidProjects\QuickSettings
.\gradlew.bat :app:assembleDebug
.\install.bat QuickSettings
```

或在工作区根目录：

```powershell
.\install.bat QuickSettings
```

## 工作区依赖

`settings.gradle.kts` 通过 `projectDir` 引用：

- `../ShizukuKit/shizuku`：Shizuku 状态/权限网关 + UserService 绑定
- `../ComposeWidgets/theme`：统一配色

签名使用 `keystore/shared.p12`，与其他 App 一致。

## 电脑端连接排查

电脑端 `adb devices` 为空、但手机开关是开着的，通常是 mDNS 发现失效（Windows 上多网卡、VPN 虚拟网卡、其他软件占用 UDP 5353 都会影响），不是开关没生效。

工作区根目录提供了自愈脚本：

```powershell
cd F:\Github\AndroidProjects
.\adb-connect.ps1
# 或手动指定端口
.\adb-connect.ps1 -Address 192.168.16.19 -Port 40687
```

脚本会重启 adb server、解析 `adb mdns services` 里的 `_adb-tls-connect._tcp`，断开端口已关闭的旧条目（`名字 (2)` 这类残留），再连接可达端点。手动排查顺序：

```powershell
adb kill-server
Start-Sleep 3
adb start-server
Start-Sleep 10
adb devices
adb mdns services
```

- `adb mdns services` 有连接端点 → `adb connect ip:port` 逐个试；
- 完全没有端点 → 在 App 里复制 `adb connect`（手机本地发现通常可用），或手机开关一次 Wi-Fi / 重启一次，清掉残留注册；
- 手动 `adb connect` 和 mDNS 自动发现会并存，同一台设备可能出现两条记录，用 `adb disconnect ip:port` 断掉多余的手动连接；
- 旧 mDNS 条目要按服务名断开：`adb disconnect "adb-XXX._adb-tls-connect._tcp"`（`ip:port` 形式对它无效）；
- 想彻底绕开 mDNS，可在 USB 连接时执行一次 `adb tcpip 5555`，之后固定用 `adb connect ip:5555`（重启手机后失效）。

## 已知限制

- **配对码无法读取**：配对码只在系统弹窗里显示，App 只能给出 `adb pair` 命令和端口。
- **无线调试只支持 Android 11+**：低版本没有这个功能，开关会写键但不生效。
- **开发者选项总开关**：关闭时无线调试不可用，界面会提示。
- **端口会变**：每次开关无线调试，随机端口都会变化；App 通过 mDNS 重新发现，通常需要 1–3 秒。
- **旧端口会残留**：关闭再打开太快时，系统旧注册还没释放，新注册会被改名成 `名字 (2)`，电脑端因此出现两个条目；关闭后等 5–10 秒再开，或执行 `adb kill-server` 清理。
- **ROM 差异**：无线调试页的 Activity 名称、系统设置搜索入口在不同 ROM 上可能不同，代码已做多级回退，但仍以真机实测为准。
- **Shizuku 激活**：红魔等非 root 设备通常需要「通过无线调试启动 Shizuku」，激活后 Shizuku 进程会一直保留 shell 身份。
