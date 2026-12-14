# shizuku（核心层）

`org.caojun.shizuku`

自研的 shell 权限桥。**不再依赖 Rikka Shizuku App**，也不再依赖 `dev.rikka.shizuku:*`。
它保留原有类名与接口，宿主无需改动调用点。

## 原理

```
宿主 App (u0_aXXX)
  ├─ RikkaShizukuUserServiceHost
  │     └─ 等待 ShellBridgeHolder 里的 binder
  └─ ShellBridgeProvider  ← IContentProvider.call("sendBinder") ← shell 进程
                                                                │
shell 进程 (UID 2000, app_process)                               │
  ├─ ShellBridgeServer.main                                      │
  ├─ ShellBridgeService (IShellBridge.Stub)                      │
  └─ UserServiceLoader → 反射实例化宿主 APK 里的 UserService ────┘
```

1. 用 adb 以 shell 身份启动 `app_process`，加载宿主 APK 里的 `ShellBridgeServer`。
2. 服务端通过反射调用 `IActivityManager.getContentProviderExternal` 拿到宿主导出的
   `ShellBridgeProvider` 远程代理，再用 `IContentProvider.call("sendBinder")`
   把 `IShellBridge` 的 binder 投递过去。
   （不能直接用 `ContentResolver.call`：它要求调用方是已注册的 app 进程，
   且会校验 opPackageName 与 UID 一致；`app_process` 两者都不满足。）
3. 宿主绑定 UserService 时，服务端用 `Class.forName` 实例化宿主 APK 里的类并返回其 binder。
4. `UserService` 运行在 shell 进程里，因此拥有 UID 2000 的权限。

## 类

| 类 | 说明 |
|---|---|
| `ShizukuState` | 四种状态：未安装 / 未运行 / 未授权 / 就绪（语义保留，阶段 A 不出现“未安装”） |
| `ShizukuLauncher` | 状态查询入口 |
| `ShizukuGateway` | 状态/权限抽象接口，便于单测注入假实现 |
| `RikkaShizukuGateway` | 基于自研 shell 桥的实现（类名保留以兼容宿主） |
| `ShizukuUserServiceHost` | 绑定 UserService 的抽象接口 |
| `RikkaShizukuUserServiceHost` | 基于自研 shell 桥的实现（类名保留以兼容宿主） |
| `ShellBridgeProvider` | 接收 shell 进程推来的 binder；只接受 shell/root |
| `ShellBridgeHolder` | 宿主侧 binder 缓存与死亡监听 |
| `ShizukuSetupActivity` | “启动 Shizuku”界面（连接 / 配对 / 进度） |
| `ShellBridgeStarter` | App 内无线调试启动流程（mDNS → TLS → 配对 → 启动 → 等 binder） |
| `PairingCodeOverlay` | 系统配对页面之上的配对码输入悬浮窗 |
| `adb.AdbKey` | ADB 密钥与自签名证书（持久化在 `filesDir/shellbridge`） |
| `adb.AdbClient` | 最小 ADB 客户端（CNXN / STLS / TLS / AUTH / shell） |
| `adb.AdbPairing` | SPAKE2 + AES-GCM 配对 |
| `adb.AdbMdns` | mDNS 发现无线调试端口（Android 14+ 用 `registerServiceInfoCallback`） |
| `server.ShellBridgeServer` | `app_process` 入口 |
| `server.ShellBridgeService` | 服务端 AIDL 实现，校验调用方 UID |
| `server.UserServiceLoader` | 反射实例化 UserService |

## 阶段 B：App 内无线调试启动（当前）

宿主点击“启动 Shizuku”后，`ShizukuLauncher.openApp()` 打开 `ShizukuSetupActivity`，
在 App 内完成：

1. mDNS 发现 `_adb-tls-connect._tcp`，拿到无线调试端口；
2. TLS 连接 adbd，用本 App 的 ADB 密钥做认证；
3. 未配对时等待 `_adb-tls-pairing._tcp`，在系统配对页面之上弹悬浮窗输入配对码；
4. 配对成功后重新连接，执行
   `env CLASSPATH=<base.apk> app_process /system/bin org.caojun.shizuku.server.ShellBridgeServer ...`；
5. 等待 `ShellBridgeProvider` 收到 binder。

### 为什么配对码要输入到悬浮窗

系统“使用配对码配对设备”页面一旦离开前台，配对端口就会关闭。
所以输入框必须用 `TYPE_APPLICATION_OVERLAY` 浮在系统页面之上，系统页面保持 resumed。

### 配对与授权

- 配对是**按 App 的 ADB 密钥**授权的，不是按包名；
- 每个 App 的密钥保存在自己的 `filesDir/shellbridge/`，所以**每个 App 第一次都要配对一次**；
- 显示名格式为 `shellbridge@<包名最后一段>`，例如 `shellbridge@autoocrtask`、
  `shellbridge@autoledger`，在系统“已配对的设备”里可以直接区分；
- 同一 App 覆盖安装、手机重启不需要重新配对；
- 卸载/清除数据、在“已配对设备”里移除对应条目后需要重新配对。

### Android 16 的后台进程限制

Android 16 的 adbd 在 shell 命令结束时会把后台子进程一起杀掉（`setsid`/`nohup` 也无效）。
因此服务端作为**前台 shell 命令**运行，由 `AdbClient.openShell()` 保持连接。
代价是：宿主进程被杀死/强制停止后，服务端也会退出；下次打开 App 点一次“启动 Shizuku”即可，
不需要重新配对。

### 调试日志

debuggable 包的客户端日志写在 `files/shellbridge-debug.log`：

```powershell
adb shell run-as org.caojun.autoocrtask cat files/shellbridge-debug.log
```

服务端日志仍在 `/data/local/tmp/shellbridge.log`。

## 手动 adb 启动（备用）

### 1. 安装宿主 App

正常安装 debug APK，例如：

```powershell
adb install -r AutoOcrTask\app\build\outputs\apk\debug\app-debug.apk
```

### 2. 推送并执行启动脚本

```powershell
adb push ShizukuKit\scripts\start-shellbridge.sh /data/local/tmp/
adb shell sh /data/local/tmp/start-shellbridge.sh org.caojun.autoocrtask
```

脚本会：

- 用 `pm path` 找到宿主 APK；
- 用 `cmd package list packages -U` 找到宿主 UID；
- 以 `CLASSPATH=<base.apk>` 启动 `org.caojun.shizuku.server.ShellBridgeServer`。

### 3. 查看日志

```powershell
adb shell cat /data/local/tmp/shellbridge.log
```

正常应看到：

```
[ShellBridge] server starting uid=2000 authority=org.caojun.autoocrtask.shizuku
[ShellBridge] push start -> org.caojun.autoocrtask.shizuku
[ShellBridge] got provider: android.content.ContentProviderProxy
[ShellBridge] push call returned reply=false
[ShellBridge] entering looper
```

`reply=false` 是正常成功路径：`ShellBridgeProvider.call()` 返回 `null`。

同时宿主日志里应有 `ShellBridge: shell bridge binder received`。

### 4. 在 App 里跑一次自动化

打开 AutoOcrTask 的录屏/自动化功能，触发：

```kotlin
ShizukuUiAutomation(context).withSession { session ->
    session.tap(x, y)
}
```

成功即表示整条链路打通。

## 安全边界

- `ShellBridgeProvider` 的 `call()` 校验 `Binder.getCallingUid()` 必须是 shell(2000) 或 root(0)。
- `ShellBridgeService` 校验调用方 UID：启动脚本传入 `hostUid` 时严格比对；
  未传入时以第一次调用的 UID 为准，后续不一致直接 `SecurityException`。
- 服务端只暴露 `bindUserService(className)`，不提供任意命令执行接口；
  具体能做什么仍由宿主自己的 UserService 决定。

## 已知限制

- 每个 App 的 ADB 密钥独立，因此每个宿主第一次启动都要配对一次；
  如需“一次配对、多 App 共用”，可改为同签名共享密钥或独立桥 App。
- 宿主进程被杀死/强制停止后，服务端会随 ADB 会话退出；下次打开 App 点一次
  “启动 Shizuku”即可，不需要重新配对。
- 宿主 APK 更新后，`base.apk` 路径变化，需要重新启动服务端。
- `openDownloadPage()` 返回 `false`（不再有外部下载页）。

## 绑定 UserService

```kotlin
val host: ShizukuUserServiceHost = RikkaShizukuUserServiceHost(context)

val result = host.withService(MyUserService::class.java) { binder ->
    val api = IMyService.Stub.asInterface(binder)
    api.doSomething()
}
```

`UserService` 推荐直接继承 AIDL Stub（不依赖 Context）：

```kotlin
class MyUserService : IMyService.Stub() {
    override fun doSomething(): Int { ... }
}
```

类名不能被 R8 重命名，宿主需保留：

```proguard
-keep class com.example.MyUserService { *; }
-keep class com.example.IMyService$Stub { *; }
-keep interface com.example.IMyService { *; }
```
